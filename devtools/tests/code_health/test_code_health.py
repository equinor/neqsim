"""Behavioral guards for new-debt checks and incomplete analyzer evidence."""

import json
import tempfile
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path
from unittest.mock import patch

import code_health as health


class CodeHealthTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.path = self.root / "src/main/java/neqsim/thermo/Example.java"
        self.path.parent.mkdir(parents=True)
        self.path.write_text(
            "package neqsim.thermo;\nclass Example {}\n", encoding="utf-8"
        )

    def test_new_dependency_fails_without_line_number_noise(self):
        old = health.make_baseline([], {"source"}, "base")
        self.path.write_text(
            "import neqsim.process.Process;\nclass Example {}", encoding="utf-8"
        )
        _, current, _ = health.inventory(self.root)
        introduced, _ = health.check_baseline(current, old, {"source"})
        self.assertEqual("CORE_LAYER_DEPENDENCY", introduced[0]["rule"])
        baseline = health.make_baseline(current, {"source"}, "base")
        self.path.write_text("\n\n" + self.path.read_text(), encoding="utf-8")
        self.assertEqual(
            ([], []),
            health.check_baseline(health.inventory(self.root)[1], baseline, {"source"}),
        )

    def test_comment_and_literal_do_not_create_dependencies_or_logging(self):
        self.path.write_text(
            "/* import neqsim.process.Process; */\nclass Example {\n"
            'String value="System.out.println(1);"; // System.err.print(2);\n}\n',
            encoding="utf-8",
        )
        self.assertEqual([], health.inventory(self.root)[1])

    def test_multiline_logging_and_repeated_findings_are_counted(self):
        self.path.write_text(
            'class Example { void run() { System\n.out.println("x");\n'
            'System.out.println("y"); }}',
            encoding="utf-8",
        )
        current = health.inventory(self.root)[1]
        self.assertEqual(2, len(current))
        baseline = health.make_baseline(current[:1], {"source"}, "base")
        self.assertEqual(
            1,
            sum(
                x["count"]
                for x in health.check_baseline(current, baseline, {"source"})[0]
            ),
        )

    def test_new_jama_import_is_a_finding(self):
        self.path.write_text("import Jama.Matrix;\nclass Example {}", encoding="utf-8")
        self.assertEqual("JAMA_IMPORT", health.inventory(self.root)[1][0]["rule"])

    def test_resolved_debt_is_reported(self):
        old = health.make_baseline(
            [health.finding("source", "RULE", "file.java", "statement")],
            {"source"},
            "base",
        )
        introduced, resolved = health.check_baseline([], old, {"source"})
        self.assertEqual([], introduced)
        self.assertEqual(1, resolved[0]["count"])

    def test_invalid_baseline_and_unknown_tools_fail(self):
        with self.assertRaises(ValueError):
            health.baseline_counts({"schema_version": 2, "findings": []}, {"source"})
        self.assertEqual(
            1, health.main(["--root", str(self.root), "--tools", "unknown"])
        )

    def test_missing_selected_report_cannot_pass(self):
        self.assertEqual(1, health.main(["--root", str(self.root), "--tools", "pmd"]))

    def test_reactor_pmd_reports_require_both_module_outputs(self):
        (self.root / "neqsim-agentic/src/main/java").mkdir(parents=True)
        core = self.root / "target/pmd.xml"
        mcp = self.root / "neqsim-agentic/target/pmd.xml"
        for report in (core, mcp):
            report.parent.mkdir(parents=True)
            report.write_text('<pmd version="7.17.0"/>', encoding="utf-8")
        for paths in ([core], [core, core], [mcp, mcp], [core, mcp, mcp]):
            with self.subTest(paths=paths), self.assertRaises(ValueError):
                health.require_module_pmd_reports(paths, self.root)
        health.require_module_pmd_reports([core, mcp], self.root)
        self.assertEqual([], health.read_analyzer(core, "pmd", self.root))
        self.assertEqual([], health.read_analyzer(mcp, "pmd", self.root))
        for invalid_report in ('<pmd version="7.16.0"/>', "<pmd/>"):
            with self.subTest(report=invalid_report):
                mcp.write_text(invalid_report, encoding="utf-8")
                with self.assertRaisesRegex(ValueError, "same analyzer version"):
                    health.require_module_pmd_reports([core, mcp], self.root)
                with self.assertRaisesRegex(ValueError, "same analyzer version"):
                    health.require_module_pmd_reports([mcp, core], self.root)

    def test_moved_agentic_source_paths_and_churn(self):
        relative = "neqsim-agentic/src/main/java/neqsim/util/agentic/Example.java"
        moved = self.root / relative
        moved.parent.mkdir(parents=True)
        moved.write_text("package neqsim.util.agentic; class Example {}")
        self.assertEqual(
            relative,
            health.report_path("neqsim/util/agentic/Example.java", self.root),
        )
        self.assertEqual(
            health.identity(health.finding("spotbugs", "RULE", relative, "example")),
            health.identity(
                health.finding(
                    "spotbugs",
                    "RULE",
                    "src/main/java/neqsim/util/agentic/Example.java",
                    "example",
                )
            ),
        )
        with patch.object(health.subprocess, "run") as run:
            run.return_value.returncode = 0
            run.return_value.stdout = relative + "\n"
            result = health.churn(self.root, {relative}, 5)
            self.assertIn("neqsim-agentic/src/main/java", run.call_args.args[0])
        self.assertEqual({relative: 1}, result["changes"])

    def test_empty_checkout_cannot_pass(self):
        with tempfile.TemporaryDirectory() as empty:
            with self.assertRaises(ValueError):
                health.inventory(Path(empty))

    def test_pmd_priority_namespace_and_processing_error(self):
        path = self.root / "pmd.xml"
        path.write_text(
            '<pmd xmlns="http://pmd.sourceforge.net/report/2.0.0">'
            '<file name="' + str(self.path) + '">'
            '<violation rule="Bad" priority="1" beginline="2">message</violation>'
            '<violation rule="Advisory" priority="3">message</violation></file></pmd>'
        )
        findings = health.read_analyzer(path, "pmd", self.root)
        self.assertEqual(1, len(findings))
        self.assertEqual(
            "src/main/java/neqsim/thermo/Example.java", findings[0]["path"]
        )
        old = health.make_baseline(findings, {"pmd"}, "base")
        path.write_text(path.read_text().replace('priority="1"', 'priority="2"'))
        self.assertTrue(
            health.check_baseline(
                health.read_analyzer(path, "pmd", self.root), old, {"pmd"}
            )[0]
        )
        path.write_text('<pmd><processingerror msg="failed"/></pmd>')
        with self.assertRaises(ValueError):
            health.read_analyzer(path, "pmd", self.root)

    def test_spotbugs_completion_missing_classes_and_path(self):
        path = self.root / "bugs.xml"
        path.write_text(
            '<BugCollection><FindBugsSummary total_classes="1" total_bugs="1"/><Errors errors="0" missingClasses="0"/>'
            '<BugInstance type="BUG" priority="2"><Class classname="neqsim.thermo.Example"/>'
            '<SourceLine sourcepath="neqsim/thermo/Example.java" start="3"/></BugInstance></BugCollection>'
        )
        findings = health.read_analyzer(path, "spotbugs", self.root)
        self.assertEqual(
            "src/main/java/neqsim/thermo/Example.java", findings[0]["path"]
        )
        path.write_text(
            path.read_text().replace('missingClasses="0"', 'missingClasses="1"')
        )
        with self.assertRaises(ValueError):
            health.read_analyzer(path, "spotbugs", self.root)
        path.write_text("<BugCollection/>")
        with self.assertRaises(ValueError):
            health.read_analyzer(path, "spotbugs", self.root)
        path.write_text(
            '<BugCollection><FindBugsSummary total_classes="1" total_bugs="1"/></BugCollection>'
        )
        with self.assertRaises(ValueError):
            health.read_analyzer(path, "spotbugs", self.root)

    def test_public_field_warning_follows_declaration_across_access_sites(self):
        warning = health.finding(
            "spotbugs",
            "PA_PUBLIC_PRIMITIVE_ATTRIBUTE",
            "src/main/java/model/Base.java",
            "P2:Class:model.Base:::|Field:model.Base:pipe:Lmodel/Pipe;:",
        )
        # Older baselines may record the subclass where SpotBugs observed an access.
        old = {
            "schema_version": 1,
            "tools": ["spotbugs"],
            "findings": [dict(warning, path="Sub.java", count=1)],
        }
        self.assertEqual(([], []), health.check_baseline([warning], old, {"spotbugs"}))
        other = dict(warning, evidence=warning["evidence"].replace(":pipe:", ":other:"))
        added, resolved = health.check_baseline(
            [warning, warning, other], old, {"spotbugs"}
        )
        self.assertEqual(2, sum(row["count"] for row in added))
        self.assertEqual([], resolved)

    def test_malformed_and_wrong_report_fail(self):
        path = self.root / "bad.xml"
        path.write_text("<pmd>")
        with self.assertRaises(ET.ParseError):
            health.read_analyzer(path, "pmd", self.root)
        path.write_text("<other/>")
        with self.assertRaises(ValueError):
            health.read_analyzer(path, "pmd", self.root)

    def test_baseline_write_then_gate_and_unmeasured_coverage(self):
        baseline = self.root / "baseline.json"
        output = self.root / "result.json"
        args = [
            "--root",
            str(self.root),
            "--baseline",
            str(baseline),
            "--output",
            str(output),
        ]
        self.assertEqual(
            0, health.main(args + ["--write-baseline", "--revision", "base"])
        )
        self.assertEqual(0, health.main(args))
        self.assertEqual(
            "not_measured", json.loads(output.read_text())["coverage"]["status"]
        )
        before = baseline.read_bytes()
        self.path.write_text("import Jama.Matrix; class Example {}")
        self.assertEqual(1, health.main(args))
        self.assertEqual(before, baseline.read_bytes())

    def test_opt_in_analyzer_profile_fails_on_execution_error(self):
        root = ET.parse(health.ROOT / "pom-core.xml").getroot()
        ns = {"m": "http://maven.apache.org/POM/4.0.0"}
        profiles = root.findall("m:profiles/m:profile", ns)
        profile = next(
            p for p in profiles if p.findtext("m:id", namespaces=ns) == "code-health"
        )
        self.assertEqual("true", profile.findtext(".//m:failOnError", namespaces=ns))
        self.assertEqual("2048", profile.findtext(".//m:maxHeap", namespaces=ns))
        self.assertEqual(
            "-XX:ActiveProcessorCount=2",
            profile.findtext(".//m:jvmArgs", namespaces=ns),
        )
        self.assertEqual("false", profile.findtext(".//m:xmlOutput", namespaces=ns))
        self.assertEqual(
            "${project.build.directory}/code-health-input",
            profile.findtext(".//m:classFilesDirectory", namespaces=ns),
        )
        self.assertEqual("true", profile.findtext(".//m:nested", namespaces=ns))

    def test_required_check_contexts_exist_on_every_pr(self):
        import yaml

        workflow = yaml.load(
            (health.ROOT / ".github/workflows/ai-code-health.yml").read_text(),
            Loader=yaml.BaseLoader,
        )
        trigger = workflow["on"]["pull_request"]
        self.assertFalse(
            isinstance(trigger, dict)
            and ("paths" in trigger or "paths-ignore" in trigger)
        )
        jobs = workflow["jobs"]
        self.assertEqual({"source", "static", "legacy-consumer"}, set(jobs))
        self.assertEqual("Code health source contracts", jobs["source"]["name"])
        self.assertEqual("Code health static analysis", jobs["static"]["name"])
        self.assertNotIn("if", jobs["source"])
        self.assertNotIn("if", jobs["static"])

        # The one-time migration receipt supplements the two unconditional
        # required checks. It must execute on the affected PR or exact branch.
        consumer = jobs["legacy-consumer"]
        self.assertEqual("Code health pre-module compiled consumer", consumer["name"])
        self.assertEqual(
            "(github.event_name == 'pull_request' && "
            "github.event.pull_request.number == 5520) || "
            "(github.event_name == 'push' && "
            "github.ref_name == 'agents/multi-pom-extraction-architecture-setup')",
            consumer["if"],
        )
        commands = "\n".join(step.get("run", "") for step in consumer["steps"])
        self.assertEqual(1, commands.count("javac --release 8 "))
        self.assertIn("javac --release 8 -cp base.jar -d client", commands)
        self.assertIn("java -cp client:base.jar LegacyConsumer base.jar", commands)
        self.assertIn(
            "java -cp client:candidate.jar LegacyConsumer candidate.jar", commands
        )
        self.assertEqual(2, commands.count("sha256sum -c client.sha256"))

    def test_static_workflow_prepares_archive_after_clean_compile(self):
        import yaml

        workflow = yaml.load(
            (health.ROOT / ".github/workflows/ai-code-health.yml").read_text(),
            Loader=yaml.BaseLoader,
        )
        steps = workflow["jobs"]["static"]["steps"]
        commands = [step.get("run", "") for step in steps]
        compile_index = next(
            i
            for i, command in enumerate(commands)
            if "clean compile pmd:pmd" in command
        )
        prepare_index = next(
            i
            for i, command in enumerate(commands)
            if command.startswith("uv run ")
            and "prepare_code_health_input.py" in command
        )
        analyze_index = next(
            i for i, command in enumerate(commands) if "spotbugs:spotbugs" in command
        )
        rules_index = next(
            i
            for i, command in enumerate(commands)
            if "spotbugs-neqsim-rules/pom.xml install" in command
        )
        self.assertLess(prepare_index, analyze_index)
        self.assertLess(rules_index, analyze_index)
        self.assertLess(compile_index, prepare_index)
        java = next(
            step
            for step in steps
            if step.get("uses", "").startswith("actions/setup-java@")
        )
        self.assertEqual("17.0.21+9", java["with"]["java-version"])
        artifact = next(
            step
            for step in steps
            if step.get("uses", "").startswith("actions/upload-artifact@")
        )
        self.assertIn(
            "target/code-health-input/manifest.json", artifact["with"]["path"]
        )
        impact = next(step for step in steps if step.get("id") == "impact")
        self.assertIn("devtools/prepare_code_health_input.py", impact["run"])

    def spotbugs_runtime_fixture(
        self, java_version="17.0.21", vm_version="17.0.21+9", bugs="", plugin=True
    ):
        path = self.root / "runtime.xml"
        count = bugs.count("<BugInstance")
        marker = (
            f'<Project><Plugin id="{health.RULES_PLUGIN}" enabled="true"/></Project>'
            if plugin
            else ""
        )
        path.write_text(
            '<BugCollection version="4.10.5">'
            + marker
            + f'<FindBugsSummary total_classes="1" total_bugs="{count}" '
            f'java_version="{java_version}" vm_version="{vm_version}"/>'
            '<Errors errors="0" missingClasses="0"/>' + bugs + "</BugCollection>"
        )
        return path

    def rules_bug(self, method="run"):
        return (
            '<BugInstance type="NEQSIM_CALORIC_WITHOUT_INIT" priority="2">'
            '<Class classname="neqsim.process.Example"/>'
            f'<Method classname="neqsim.process.Example" name="{method}" signature="()V"/>'
            '<SourceLine sourcepath="neqsim/process/Example.java" start="3" primary="true"/></BugInstance>'
        )

    def runtime_baseline(self, rules=()):
        data = health.make_baseline([], {"spotbugs"}, "base")
        data["analyzers"] = {"spotbugs": "4.10.5"}
        data["analysis_runtime"] = {
            "java_version": "17.0.21",
            "vm_version": "17.0.21+9",
        }
        path = self.root / "baseline.json"
        path.write_text(json.dumps(data))
        rules_path = self.root / health.RULES_BASELINE
        rules_path.parent.mkdir(parents=True, exist_ok=True)
        rules_path.write_text(
            json.dumps(health.make_baseline(list(rules), {"spotbugs"}, "base"))
        )
        return path

    def run_spotbugs_gate(self, report, baseline):
        return health.main(
            [
                "--root",
                str(self.root),
                "--tools",
                "spotbugs",
                "--spotbugs",
                str(report),
                "--baseline",
                str(baseline),
                "--output",
                str(self.root / "result.json"),
            ]
        )

    def test_new_neqsim_rule_finding_fails_without_touching_pinned_baseline(self):
        report = self.spotbugs_runtime_fixture(bugs=self.rules_bug())
        baseline = self.runtime_baseline()
        self.assertEqual(1, self.run_spotbugs_gate(report, baseline))
        result = json.loads((self.root / "result.json").read_text())
        self.assertEqual(
            "NEQSIM_CALORIC_WITHOUT_INIT", result["new_findings"][0]["rule"]
        )

    def test_baselined_neqsim_rule_finding_passes_and_new_method_fails(self):
        report = self.spotbugs_runtime_fixture(bugs=self.rules_bug())
        known = health.read_analyzer(report, "spotbugs", self.root)
        baseline = self.runtime_baseline(rules=known)
        self.assertEqual(0, self.run_spotbugs_gate(report, baseline))
        report = self.spotbugs_runtime_fixture(
            bugs=self.rules_bug() + self.rules_bug("other")
        )
        self.assertEqual(1, self.run_spotbugs_gate(report, baseline))

    def test_missing_rules_plugin_fails_closed(self):
        report = self.spotbugs_runtime_fixture(plugin=False)
        self.assertEqual(1, self.run_spotbugs_gate(report, self.runtime_baseline()))
        self.assertIn(
            "plugin was not loaded",
            json.loads((self.root / "result.json").read_text())["errors"][0],
        )

    @patch.dict("os.environ", {"GITHUB_ACTIONS": "true"})
    def test_github_runtime_drift_is_a_precondition_error_not_a_new_bug(self):
        report = self.spotbugs_runtime_fixture("17.0.20", "17.0.20+8")
        baseline, output = self.runtime_baseline(), self.root / "result.json"
        self.assertEqual(
            1,
            health.main(
                [
                    "--root",
                    str(self.root),
                    "--tools",
                    "spotbugs",
                    "--spotbugs",
                    str(report),
                    "--baseline",
                    str(baseline),
                    "--output",
                    str(output),
                ]
            ),
        )
        result = json.loads(output.read_text())
        self.assertIn("analysis runtime differs", result["errors"][0])
        self.assertEqual([], result["new_findings"])

    @patch.dict("os.environ", {"GITHUB_ACTIONS": "false"})
    def test_local_runtime_drift_is_preliminary_and_still_checks_findings(self):
        baseline = self.runtime_baseline()
        report = self.spotbugs_runtime_fixture("21.0.1", "21.0.1+12")
        self.assertEqual(0, self.run_spotbugs_gate(report, baseline))
        result = json.loads((self.root / "result.json").read_text())
        self.assertEqual("preliminary", result["status"])
        self.assertIn("CI gate remains authoritative", result["warnings"][0])
        report = self.spotbugs_runtime_fixture(
            "21.0.1", "21.0.1+12", bugs=self.rules_bug()
        )
        self.assertEqual(1, self.run_spotbugs_gate(report, baseline))
        result = json.loads((self.root / "result.json").read_text())
        self.assertEqual("failed", result["status"])
        self.assertEqual(
            "NEQSIM_CALORIC_WITHOUT_INIT", result["new_findings"][0]["rule"]
        )

    @patch.dict("os.environ", {"GITHUB_ACTIONS": "false"})
    def test_local_supported_versions_and_invalid_runtime(self):
        baseline = self.runtime_baseline()
        versions = [(str(feature), str(feature) + "+8") for feature in range(17, 28)]
        versions += [
            ("17.0.20", "17.0.20+8"),
            ("21.0.1", "21.0.1+12-LTS"),
            ("25-ea", "25-ea+8"),
            ("27-ea", "27-ea+12"),
            ("99", "99+1"),
        ]
        for version, vm_version in versions:
            with self.subTest(version=version, vm_version=vm_version):
                report = self.spotbugs_runtime_fixture(version, vm_version)
                self.assertEqual(0, self.run_spotbugs_gate(report, baseline))
                result = json.loads((self.root / "result.json").read_text())
                self.assertEqual("preliminary", result["status"])
                self.assertEqual(
                    {"java_version": version, "vm_version": vm_version},
                    result["analysis_runtime"],
                )
        for version in ("1.8.0_452", "16.0.2", "unknown"):
            with self.subTest(version=version):
                report = self.spotbugs_runtime_fixture(version, version)
                self.assertEqual(1, self.run_spotbugs_gate(report, baseline))
                result = json.loads((self.root / "result.json").read_text())
                self.assertIn("requires Java 17 or newer", result["errors"][0])

    @patch.dict("os.environ", {}, clear=True)
    def test_local_runtime_drift_still_rejects_new_spotbugs_finding(self):
        baseline = self.runtime_baseline()
        bug = (
            '<BugInstance type="BUG" priority="2"><Class classname="neqsim.process.Example"/>'
            '<SourceLine sourcepath="neqsim/process/Example.java" start="3"/></BugInstance>'
        )
        report = self.spotbugs_runtime_fixture("21.0.1", "21.0.1+12", bugs=bug)
        self.assertEqual(1, self.run_spotbugs_gate(report, baseline))
        result = json.loads((self.root / "result.json").read_text())
        self.assertEqual("BUG", result["new_findings"][0]["rule"])
        self.assertEqual("failed", result["status"])

    @patch.dict("os.environ", {"GITHUB_ACTIONS": "false"})
    def test_local_runtime_drift_still_rejects_analyzer_errors(self):
        baseline = self.runtime_baseline()
        report = self.spotbugs_runtime_fixture("21.0.1", "21.0.1+12")
        report.write_text(
            report.read_text().replace('missingClasses="0"', 'missingClasses="1"')
        )
        self.assertEqual(1, self.run_spotbugs_gate(report, baseline))
        self.assertIn(
            "analysis errors",
            json.loads((self.root / "result.json").read_text())["errors"][0],
        )

    def test_pinned_runtime_report_passes_without_changing_baseline(self):
        report, baseline = self.spotbugs_runtime_fixture(), self.runtime_baseline()
        previous = baseline.read_bytes()
        self.assertEqual(
            0,
            health.main(
                [
                    "--root",
                    str(self.root),
                    "--tools",
                    "spotbugs",
                    "--spotbugs",
                    str(report),
                    "--baseline",
                    str(baseline),
                ]
            ),
        )
        self.assertEqual(previous, baseline.read_bytes())

    def test_baseline_creation_records_runtime(self):
        report, baseline = self.spotbugs_runtime_fixture(), self.root / "baseline.json"
        self.assertEqual(
            0,
            health.main(
                [
                    "--root",
                    str(self.root),
                    "--tools",
                    "spotbugs",
                    "--spotbugs",
                    str(report),
                    "--baseline",
                    str(baseline),
                    "--write-baseline",
                    "--revision",
                    "base",
                ]
            ),
        )
        self.assertEqual(
            {"java_version": "17.0.21", "vm_version": "17.0.21+9"},
            json.loads(baseline.read_text())["analysis_runtime"],
        )

    def test_empty_runtime_baseline_metadata_is_rejected(self):
        report, baseline = self.spotbugs_runtime_fixture(), self.runtime_baseline()
        data = json.loads(baseline.read_text())
        data["analysis_runtime"] = {}
        baseline.write_text(json.dumps(data))
        self.assertEqual(
            1,
            health.main(
                [
                    "--root",
                    str(self.root),
                    "--tools",
                    "spotbugs",
                    "--spotbugs",
                    str(report),
                    "--baseline",
                    str(baseline),
                ]
            ),
        )

    def test_missing_runtime_baseline_metadata_is_rejected(self):
        report, baseline = self.spotbugs_runtime_fixture(), self.runtime_baseline()
        data = json.loads(baseline.read_text())
        del data["analysis_runtime"]
        baseline.write_text(json.dumps(data))
        self.assertEqual(
            1,
            health.main(
                [
                    "--root",
                    str(self.root),
                    "--tools",
                    "spotbugs",
                    "--spotbugs",
                    str(report),
                    "--baseline",
                    str(baseline),
                ]
            ),
        )


if __name__ == "__main__":
    unittest.main()
