"""Exercise the release workflow's version gate against real Git commits."""

import os
import shutil
import subprocess
import tempfile
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

import yaml

MAVEN_NAMESPACE = {"m": "http://maven.apache.org/POM/4.0.0"}
WORKFLOW = (
    Path(__file__).resolve().parents[2]
    / ".github/workflows/publish-create-versioned-github-release.yml"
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
        project = ET.parse(WORKFLOW.parents[2] / "pom.xml").getroot()
        self.release_revision = project.findtext(
            "m:properties/m:revision", namespaces=MAVEN_NAMESPACE
        )
        if not self.release_revision:
            raise AssertionError("Missing Maven revision in root pom.xml")
        self.stable_revision = self.release_revision.split("-", maxsplit=1)[0]
        stable_prefix, patch = self.stable_revision.rsplit(".", maxsplit=1)
        if not patch.isdigit():
            raise AssertionError(
                f"Root Maven revision is not a numeric patch version: {self.release_revision}"
            )
        self.next_patch_revision = f"{stable_prefix}.{int(patch) + 1}"
        self.prerelease_revision = f"{self.stable_revision}-candidate"
        self.next_revision = f"{self.release_revision}-candidate"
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
        before = self.commit(self.release_revision)
        intermediate = self.commit(self.next_revision)
        after = self.commit(self.next_revision, "<description>changed</description>")
        for start, expected in ((before, "true"), (intermediate, "false")):
            with self.subTest(start=start):
                result, output = self.run_gate("push", start, after)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertEqual(output, f"release_requested={expected}\n")

    def test_missing_revision_fails_closed(self):
        before = self.commit(self.release_revision)
        after = self.commit(None)
        result, output = self.run_gate("push", before, after)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Missing or unresolved core revision", result.stderr)
        self.assertEqual(output, "")

    def test_shallow_checkout_fetches_before_commit(self):
        before = self.commit(self.release_revision)
        after = self.commit(self.next_revision)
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
        for revision in (self.release_revision, ""):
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

    def test_central_requires_matching_selected_tag_and_poms(self):
        central_workflow = WORKFLOW.with_name("publish-package-to-maven-central.yml")
        central_jobs = yaml.safe_load(central_workflow.read_text(encoding="utf-8"))[
            "jobs"
        ]
        step = next(
            step
            for step in central_jobs["publish"]["steps"]
            if step.get("id") == "release_version"
        )
        scripts = self.repo / ".github/scripts"
        scripts.mkdir(parents=True)
        shutil.copy2(WORKFLOW.parent.parent / "scripts/release_versions.py", scripts)
        mcp = self.repo / "neqsim-mcp-server"
        mcp.mkdir()
        version = self.release_revision
        mismatched_tag = f"v{version}-candidate"
        self.commit(version)
        (mcp / "pom.xml").write_text(
            '<project xmlns="http://maven.apache.org/POM/4.0.0">'
            f"<version>{version}</version><properties><revision>{version}"
            "</revision></properties></project>",
            encoding="utf-8",
        )
        for ref_type, ref, expected in (
            ("tag", f"v{version}", True),
            ("tag", mismatched_tag, False),
            ("branch", "master", False),
        ):
            output = self.repo / "output"
            output.write_text("", encoding="utf-8")
            result = subprocess.run(
                ["bash", "-e", "-c", step["run"]],
                cwd=self.repo,
                env=dict(
                    os.environ,
                    GITHUB_OUTPUT=str(output),
                    GITHUB_REF_TYPE=ref_type,
                    GITHUB_REF_NAME=ref,
                    RELEASE_TAG="",
                ),
                capture_output=True,
                text=True,
                check=False,
            )
            with self.subTest(ref=ref):
                self.assertEqual(result.returncode == 0, expected, result.stderr)
                self.assertEqual(
                    output.read_text(encoding="utf-8"),
                    f"version={version}\n" if expected else "",
                )

        steps = central_jobs["publish"]["steps"]
        names = [item.get("name") for item in steps]
        self.assertLess(
            names.index("Rehearse signed reactor bundle without uploading"),
            names.index("Verify signed reactor bundle"),
        )
        self.assertLess(
            names.index("Verify signed reactor bundle"), names.index("Publish package")
        )
        rehearsal = steps[
            names.index("Rehearse signed reactor bundle without uploading")
        ]
        self.assertIn("-DskipUpload=true", rehearsal["run"])
        self.assertIn("-DcentralBaseUrl=http://127.0.0.1:9", rehearsal["run"])

    def test_prerelease_container_does_not_replace_latest(self):
        workflow = yaml.safe_load(
            WORKFLOW.with_name("publish-build-mcp-server-release.yml").read_text(
                encoding="utf-8"
            )
        )
        step = next(
            item
            for item in workflow["jobs"]["build_docker"]["steps"]
            if item.get("name") == "Push qualified image"
        )
        self.assertEqual(
            step["env"]["PROMOTE_LATEST"],
            "${{ github.event_name == 'release' && !github.event.release.prerelease }}",
        )
        fake_bin = self.repo / "bin"
        fake_bin.mkdir()
        docker = fake_bin / "docker"
        docker.write_text('#!/bin/sh\nprintf "%s\\n" "$*" >> "$DOCKER_LOG"\n')
        docker.chmod(0o755)
        log = self.repo / "docker.log"
        for version, stable_release, latest in (
            (self.prerelease_revision, "true", False),
            (self.stable_revision, "false", False),
            (self.stable_revision, "true", True),
        ):
            log.write_text("")
            subprocess.run(
                ["bash", "-e", "-c", step["run"]],
                cwd=self.repo,
                env=dict(
                    os.environ,
                    PATH=f"{fake_bin}:{os.environ['PATH']}",
                    DOCKER_LOG=str(log),
                    IMAGE="example/image",
                    VERSION=version,
                    PROMOTE_LATEST=stable_release,
                ),
                check=True,
            )
            self.assertIn(f"push example/image:{version}", log.read_text())
            self.assertEqual("example/image:latest" in log.read_text(), latest)

    def test_core_image_only_publishes_matching_release_without_implicit_latest(self):
        workflow = yaml.safe_load(
            WORKFLOW.with_name(
                "publish-build-and-publish-neqsim-docker-image.yml"
            ).read_text(encoding="utf-8")
        )
        jobs = workflow["jobs"]
        build = jobs["build_and_push"]
        self.assertEqual(build["needs"], "check_core_release")
        self.assertEqual(
            build["if"], "needs.check_core_release.outputs.publish == 'true'"
        )
        metadata = next(step for step in build["steps"] if step.get("id") == "meta")
        self.assertEqual(metadata["with"]["flavor"], "latest=false")
        self.assertIn(
            "type=raw,value=latest,enable=${{ github.event_name == 'release' "
            "&& !github.event.release.prerelease "
            "&& !contains(github.event.release.tag_name, '-') }}",
            metadata["with"]["tags"],
        )

        gate = next(
            step
            for step in jobs["check_core_release"]["steps"]
            if step.get("id") == "version"
        )
        for revision, tag, expected in (
            (self.stable_revision, f"v{self.stable_revision}", True),
            (self.stable_revision, self.stable_revision, True),
            (self.stable_revision, f"v{self.stable_revision}-candidate", False),
            (
                self.prerelease_revision,
                f"v{self.prerelease_revision}",
                True,
            ),
        ):
            with self.subTest(revision=revision, tag=tag):
                self.commit(revision)
                output = self.repo / "output"
                output.write_text("", encoding="utf-8")
                result = subprocess.run(
                    ["bash", "-e", "-c", gate["run"]],
                    cwd=self.repo,
                    env=dict(os.environ, RELEASE_TAG=tag, GITHUB_OUTPUT=str(output)),
                    capture_output=True,
                    text=True,
                    check=False,
                )
                self.assertEqual(result.returncode, 0, result.stderr)
                expected_output = f"publish={str(expected).lower()}\n"
                if expected:
                    expected_output = f"release_tag={tag}\n" + expected_output
                self.assertEqual(
                    output.read_text(encoding="utf-8"),
                    expected_output,
                )
        self.commit(None)
        result = subprocess.run(
            ["bash", "-e", "-c", gate["run"]],
            cwd=self.repo,
            env=dict(
                os.environ,
                RELEASE_TAG=f"v{self.stable_revision}",
                GITHUB_OUTPUT=str(output),
            ),
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Missing core revision", result.stderr)
        self.commit(self.stable_revision)
        result = subprocess.run(
            ["bash", "-e", "-c", gate["run"]],
            cwd=self.repo,
            env=dict(os.environ, RELEASE_TAG="", GITHUB_OUTPUT=str(output)),
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Release tag is missing", result.stdout)

    def test_independent_mcp_uses_server_tag_and_core_dependency(self):
        workflow = yaml.safe_load(
            WORKFLOW.with_name("publish-build-mcp-server-release.yml").read_text(
                encoding="utf-8"
            )
        )
        step = next(
            item
            for item in workflow["jobs"]["build_mcp_server"]["steps"]
            if item.get("id") == "mcp_version"
        )
        scripts = self.repo / ".github/scripts"
        scripts.mkdir(parents=True)
        shutil.copy2(WORKFLOW.parent.parent / "scripts/release_versions.py", scripts)
        mcp = self.repo / "neqsim-mcp-server"
        mcp.mkdir()
        core_version = self.release_revision
        server_version = self.next_patch_revision
        self.commit(core_version)
        (mcp / "pom.xml").write_text(
            '<project xmlns="http://maven.apache.org/POM/4.0.0">'
            f"<version>{server_version}</version><properties><revision>{core_version}"
            "</revision></properties></project>",
            encoding="utf-8",
        )
        fake_bin = self.repo / "bin"
        fake_bin.mkdir()
        maven = fake_bin / "mvn"
        maven.write_text(
            '#!/bin/sh\ncase "$*" in *neqsim-mcp-server/pom.xml*) echo "$SERVER_VERSION";; '
            '*) echo "$CORE_VERSION";; esac\n'
        )
        maven.chmod(0o755)
        for ref_type, ref, expected in (
            ("tag", f"v{server_version}", True),
            ("tag", f"v{core_version}", False),
            ("branch", "master", False),
        ):
            output = self.repo / "output"
            output.write_text("", encoding="utf-8")
            result = subprocess.run(
                ["bash", "-e", "-c", step["run"]],
                cwd=self.repo,
                env=dict(
                    os.environ,
                    PATH=f"{fake_bin}:{os.environ['PATH']}",
                    GITHUB_OUTPUT=str(output),
                    GITHUB_EVENT_NAME="workflow_dispatch",
                    GITHUB_REF_TYPE=ref_type,
                    GITHUB_REF_NAME=ref,
                    SERVER_VERSION=server_version,
                    CORE_VERSION=core_version,
                ),
                capture_output=True,
                text=True,
                check=False,
            )
            with self.subTest(ref=ref):
                self.assertEqual(result.returncode == 0, expected, result.stderr)
                self.assertEqual(
                    output.read_text(encoding="utf-8"),
                    (
                        f"core_version={core_version}\nneqsim_version={server_version}\n"
                        if expected
                        else ""
                    ),
                )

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

        runner_version = self.release_revision
        jar = self.repo / f"neqsim-mcp-server-{runner_version}-runner.jar"
        jar.write_bytes(b"tested runner")
        checksum = subprocess.check_output(["sha256sum", jar.name], cwd=self.repo)
        sidecar = self.repo / (jar.name + ".sha256")
        sidecar.write_bytes(checksum)
        env = dict(
            os.environ,
            VERSION=runner_version,
            DIGEST=checksum.decode().split()[0],
        )

        def check(expected):
            result = subprocess.run(
                ["bash", "-e", "-c", steps[verify]["run"]],
                cwd=self.repo,
                env=env,
                capture_output=True,
            )
            self.assertEqual(result.returncode == 0, expected, result.stderr)

        check(True)
        extra = self.repo / "neqsim-mcp-server-stale-runner.jar"
        extra.touch()
        check(False)
        extra.unlink()
        jar.write_bytes(b"substituted runner")
        check(False)
        sidecar.write_bytes(
            subprocess.check_output(["sha256sum", jar.name], cwd=self.repo)
        )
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
            index
            for index, step in enumerate(steps)
            if step.get("name") == "Publish package"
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
