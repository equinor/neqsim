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
        for step_id, filename in (("java", "pom.xml"), ("java-8", "pomJava8.xml")):
            for revision in ("3.30.0", ""):
                with self.subTest(step=step_id, revision=revision):
                    (self.repo / filename).write_text(
                        "<project><properties>"
                        f"<revision>{revision}</revision>"
                        "</properties></project>\n",
                        encoding="utf-8",
                    )
                    output = self.repo / "output"
                    output.write_text("", encoding="utf-8")
                    result = subprocess.run(
                        ["bash", "-e", "-c", steps[step_id]["run"]],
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
                "pom-processJava8.xml",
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

    def test_relocated_mcp_changes_trigger_build_and_guard_precedes_login(self):
        mcp_workflow = WORKFLOW.with_name("publish-build-mcp-server-release.yml")
        workflow = yaml.safe_load(mcp_workflow.read_text(encoding="utf-8"))
        # PyYAML YAML 1.1 parses the unquoted GitHub Actions key on as True.
        paths = workflow[True]["push"]["paths"]
        self.assertIn("neqsim-agentic/**", paths)
        self.assertIn("neqsim-distribution/pom*.xml", paths)
        steps = workflow["jobs"]["build_docker"]["steps"]
        names = [step.get("name") for step in steps]
        self.assertLess(
            names.index("Reject unqualified modular release"),
            names.index("Log in to GitHub Container Registry"),
        )
        self.assertLess(
            names.index("Reject unqualified modular release"),
            names.index("Build and push Docker image"),
        )

    def test_release_mcp_install_skips_unused_jacoco_reports(self):
        mcp_workflow = WORKFLOW.with_name("publish-build-mcp-server-release.yml")
        mcp_jobs = yaml.safe_load(mcp_workflow.read_text(encoding="utf-8"))["jobs"]
        for steps in (
            self.jobs["compile_mcp_server"]["steps"],
            mcp_jobs["build_mcp_server"]["steps"],
        ):
            install = next(
                step
                for step in steps
                if step.get("name") == "Install MCP library and process dependency"
            )
            self.assertIn("-Djacoco.skip=true", install["run"])

    def test_mcp_docker_artifact_contains_only_the_versioned_runner(self):
        mcp_workflow = WORKFLOW.with_name("publish-build-mcp-server-release.yml")
        jobs = yaml.safe_load(mcp_workflow.read_text(encoding="utf-8"))["jobs"]
        upload = next(
            step
            for step in jobs["build_mcp_server"]["steps"]
            if step.get("uses", "").startswith("actions/upload-artifact@")
        )
        base = (
            "neqsim-mcp-server/target/neqsim-mcp-server-"
            "${{ steps.mcp_version.outputs.neqsim_version }}-runner.jar"
        )
        self.assertEqual(upload["with"]["path"].splitlines(), [base, base + ".sha256"])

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
        java8_build = next(
            index
            for index, step in enumerate(steps)
            if step.get("name") == "Publish package (Java 8)"
        )
        modern_build = next(
            index for index, step in enumerate(steps) if step.get("name") == "Publish package"
        )
        self.assertEqual([version for _, version in java_setups], ["8", "21"])
        self.assertLess(java_setups[0][0], java8_build)
        self.assertLess(java8_build, java_setups[1][0])
        self.assertLess(java_setups[1][0], modern_build)
        for step in steps:
            if "./mvnw" in step.get("run", ""):
                with self.subTest(step=step.get("name")):
                    self.assertIn("-Djacoco.skip=true", step["run"])
        for job in ("compile_java", "compile_java_8", "compile_mcp_server"):
            for step in self.jobs[job]["steps"]:
                command = step.get("run", "")
                if "mvn -B" in command and "cd neqsim-mcp-server" not in command:
                    with self.subTest(job=job, step=step.get("name")):
                        self.assertIn("-Djacoco.skip=true", command)

    def test_all_release_builds_require_gate_and_matching_versions(self):
        expected = (
            "needs.get_versions.outputs.release_requested == 'true' && "
            "needs.get_versions.outputs.version_8 == needs.get_versions.outputs.version"
        )
        for job in ("compile_java", "compile_java_8", "compile_mcp_server"):
            with self.subTest(job=job):
                self.assertIn(expected, self.jobs[job]["if"])
        self.assertIn(
            "steps.release-gate.outputs.release_requested",
            self.jobs["get_versions"]["outputs"]["release_requested"],
        )
        self.assertIn("compile_java", self.jobs["create_release"]["needs"])
        self.assertIn("compile_java_8", self.jobs["create_release"]["needs"])
        self.assertIn("compile_mcp_server", self.jobs["create_release"]["needs"])
