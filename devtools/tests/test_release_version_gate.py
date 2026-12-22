"""Exercise the release workflow's version gate against real Git commits."""

import os
import subprocess
import tempfile
import unittest
from pathlib import Path

import yaml

WORKFLOW = (
    Path(__file__).resolve().parents[2]
    / ".github/workflows/publish-create-release-after-merge.yml"
)


class ReleaseVersionGateTest(unittest.TestCase):
    """Only a core revision change or manual dispatch requests release builds."""

    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.repo = Path(self.temporary.name)
        self.git("init", "-q")
        self.git("config", "user.name", "Release gate test")
        self.git("config", "user.email", "test@example.invalid")
        workflow = yaml.safe_load(WORKFLOW.read_text(encoding="utf-8"))
        self.jobs = workflow["jobs"]
        self.step = next(
            step
            for step in self.jobs["get_versions"]["steps"]
            if step.get("id") == "release-gate"
        )

    def git(self, *args):
        return subprocess.check_output(
            ["git", *args], cwd=self.repo, text=True, stderr=subprocess.PIPE
        ).strip()

    def commit(self, revision, extra=""):
        pom = (
            '<project xmlns="http://maven.apache.org/POM/4.0.0">'
            "<properties>{}</properties>{}</project>"
        ).format(
            f"<revision>{revision}</revision>" if revision is not None else "",
            extra,
        )
        (self.repo / "pom.xml").write_text(pom, encoding="utf-8")
        self.git("add", "pom.xml")
        self.git("commit", "-q", "--allow-empty", "-m", "test")
        return self.git("rev-parse", "HEAD")

    def run_gate(self, event, before="", after=""):
        output = self.repo / "output"
        output.write_text("", encoding="utf-8")
        result = subprocess.run(
            ["bash", "-e", "-c", self.step["run"]],
            cwd=self.repo,
            env=dict(
                os.environ,
                EVENT_NAME=event,
                BEFORE_SHA=before,
                AFTER_SHA=after,
                GITHUB_OUTPUT=str(output),
            ),
            capture_output=True,
            text=True,
            check=False,
        )
        return result, output.read_text(encoding="utf-8")

    def test_push_compares_before_and_after_not_only_last_commit(self):
        before = self.commit("3.30.0")
        intermediate = self.commit("3.30.1")
        after = self.commit("3.30.1", "<description>changed</description>")
        for start, expected in ((before, "true"), (intermediate, "false")):
            with self.subTest(start=start):
                result, output = self.run_gate("push", start, after)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertEqual(output, f"release_requested={expected}\n")

    def test_missing_revision_fails_closed(self):
        before = self.commit("3.30.0")
        after = self.commit(None)
        result, output = self.run_gate("push", before, after)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Missing or unresolved core revision", result.stderr)
        self.assertEqual(output, "")

    def test_shallow_checkout_fetches_before_commit(self):
        before = self.commit("3.30.0")
        after = self.commit("3.30.1")
        clone = self.repo / "shallow"
        subprocess.run(
            ["git", "clone", "-q", "--depth", "1", self.repo.as_uri(), str(clone)],
            check=True,
        )
        self.repo = clone
        result, output = self.run_gate("push", before, after)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(output, "release_requested=true\n")

    def test_manual_dispatch_bypasses_comparison(self):
        result, output = self.run_gate("workflow_dispatch")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(output, "release_requested=true\n")

    def test_reactor_versions_resolve_revision_and_reject_missing_values(self):
        steps = {step.get("id"): step for step in self.jobs["get_versions"]["steps"]}
        for revision in ("3.30.0", ""):
            with self.subTest(revision=revision):
                (self.repo / "pom.xml").write_text(
                    "<project><properties>"
                    f"<revision>{revision}</revision>"
                    "</properties></project>\n",
                    encoding="utf-8",
                )
                output = self.repo / "output"
                output.write_text("", encoding="utf-8")
                result = subprocess.run(
                    ["bash", "-e", "-c", steps["java"]["run"]],
                    cwd=self.repo,
                    env=dict(os.environ, GITHUB_OUTPUT=str(output)),
                    capture_output=True,
                    text=True,
                    check=False,
                )
                self.assertEqual(result.returncode == 0, bool(revision))
                self.assertEqual(
                    output.read_text(encoding="utf-8"),
                    f"version={revision}\n" if revision else "",
                )

    def test_unqualified_reactor_publication_fails_closed(self):
        central_workflow = WORKFLOW.with_name("publish-package-to-maven-central.yml")
        central_jobs = yaml.safe_load(central_workflow.read_text(encoding="utf-8"))[
            "jobs"
        ]
        mcp_workflow = WORKFLOW.with_name("publish-build-mcp-server-release.yml")
        mcp_jobs = yaml.safe_load(mcp_workflow.read_text(encoding="utf-8"))["jobs"]
        for steps in (
            self.jobs["get_versions"]["steps"],
            central_jobs["publish"]["steps"],
            mcp_jobs["build_docker"]["steps"],
        ):
            guard = next(
                step
                for step in steps
                if step.get("name") == "Reject unqualified modular release"
            )
            for marker in (
                None,
                "pom-process.xml",
            ):
                with self.subTest(marker=marker, guard=guard):
                    if marker:
                        (self.repo / marker).touch()
                    try:
                        result = subprocess.run(
                            ["bash", "-e", "-c", guard["run"]],
                            cwd=self.repo,
                            capture_output=True,
                            text=True,
                            check=False,
                        )
                        self.assertEqual(result.returncode, int(marker is not None))
                        if marker:
                            self.assertIn("Modular NeqSim release is blocked", result.stdout)
                    finally:
                        if marker:
                            (self.repo / marker).unlink()

    def test_mcp_qualification_precedes_publication(self):
        mcp_workflow = WORKFLOW.with_name("publish-build-mcp-server-release.yml")
        workflow = yaml.safe_load(mcp_workflow.read_text(encoding="utf-8"))
        # PyYAML YAML 1.1 parses the unquoted GitHub Actions key on as True.
        paths = workflow[True]["push"]["paths"]
        self.assertIn("neqsim-mcp-server/**", paths)
        self.assertIn("neqsim-thermo/pom*.xml", paths)
        self.assertIn("neqsim-distribution/pom*.xml", paths)
        self.assertIn("neqsim-thermo/pom*.xml", workflow[True]["pull_request"]["paths"])
        steps = workflow["jobs"]["build_docker"]["steps"]
        names = [step.get("name") for step in steps]
        self.assertIn("pull_request", workflow[True])
        build = workflow["jobs"]["build_mcp_server"]
        self.assertEqual(workflow["jobs"]["build_docker"]["needs"], "build_mcp_server")
        commands = "\n".join(step.get("run", "") for step in build["steps"])
        self.assertIn("-Pserver clean package", commands)
        self.assertNotIn(" -pl ", commands)
        self.assertIn("neqsim-thermo/target/neqsim-thermo-$VERSION.jar", commands)
        self.assertIn("cmp thermo.class standalone-thermo.class", commands)
        verify = names.index("Verify downloaded runner")
        qualify = names.index("Qualify container")
        guard = names.index("Reject unqualified modular release")
        login = names.index("Log in to GitHub Container Registry")
        push = names.index("Push qualified image")
        self.assertLess(verify, qualify)
        self.assertLess(qualify, guard)
        self.assertLess(guard, login)
        self.assertLess(login, push)
        for index in (guard, login, push):
            self.assertEqual(
                steps[index]["if"],
                "github.event_name == 'release' || github.event_name == 'workflow_dispatch'",
            )

        jar = self.repo / "neqsim-mcp-server-3.32.0-runner.jar"
        jar.write_bytes(b"tested runner")
        checksum = subprocess.check_output(["sha256sum", jar.name], cwd=self.repo)
        sidecar = self.repo / (jar.name + ".sha256")
        sidecar.write_bytes(checksum)
        env = dict(os.environ, VERSION="3.32.0", DIGEST=checksum.decode().split()[0])

        def check(expected):
            result = subprocess.run(
                ["bash", "-e", "-c", steps[verify]["run"]],
                cwd=self.repo, env=env, capture_output=True,
            )
            self.assertEqual(result.returncode == 0, expected, result.stderr)

        check(True)
        extra = self.repo / "neqsim-mcp-server-stale-runner.jar"
        extra.touch()
        check(False)
        extra.unlink()
        jar.write_bytes(b"substituted runner")
        check(False)
        sidecar.write_bytes(subprocess.check_output(["sha256sum", jar.name], cwd=self.repo))
        check(False)

    def test_release_builds_skip_unused_coverage_and_use_matching_jdks(self):
        central_workflow = WORKFLOW.with_name("publish-package-to-maven-central.yml")
        steps = yaml.safe_load(central_workflow.read_text(encoding="utf-8"))["jobs"][
            "publish"
        ]["steps"]
        java_setups = [
            (index, step["with"]["java-version"])
            for index, step in enumerate(steps)
            if step.get("uses", "").startswith("actions/setup-java@")
        ]
        modern_build = next(
            index for index, step in enumerate(steps) if step.get("name") == "Publish package"
        )
        self.assertEqual([version for _, version in java_setups], ["21"])
        self.assertLess(java_setups[0][0], modern_build)
        for step in steps:
            if "./mvnw" in step.get("run", ""):
                with self.subTest(step=step.get("name")):
                    self.assertIn("-Djacoco.skip=true", step["run"])
        for job in ("compile_java", "compile_mcp_server"):
            for step in self.jobs[job]["steps"]:
                command = step.get("run", "")
                if "mvn -B" in command and "cd neqsim-mcp-server" not in command:
                    with self.subTest(job=job, step=step.get("name")):
                        self.assertIn("-Djacoco.skip=true", command)

    def test_all_release_builds_require_gate_and_matching_versions(self):
        expected = "needs.get_versions.outputs.release_requested == 'true'"
        for job in ("compile_java", "compile_mcp_server"):
            with self.subTest(job=job):
                self.assertIn(expected, self.jobs[job]["if"])
        self.assertIn(
            "steps.release-gate.outputs.release_requested",
            self.jobs["get_versions"]["outputs"]["release_requested"],
        )
        self.assertIn("compile_java", self.jobs["create_release"]["needs"])
        self.assertNotIn("compile_java_8", self.jobs)
        self.assertIn("compile_mcp_server", self.jobs["create_release"]["needs"])
