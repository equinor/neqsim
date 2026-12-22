"""Tests for the Agent Plugins 1.0 packager (``build_agent_plugin.py``).

Uses a synthetic mini-repo so the tests do not depend on sibling checkouts.
"""

from __future__ import annotations

import base64
import io
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest import mock

import pytest

pytestmark = pytest.mark.ci

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import build_agent_plugin as bap
import java_locator as jl

REGISTRY_PYTHON = os.path.normcase(os.path.abspath(sys.executable))


def _write(path: Path, text: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding="utf-8")


def _installer_source(**settings):
    source = (Path(bap.__file__).parent / "plugin_installer.py").read_text(
        encoding="utf-8"
    )
    names = {
        "pinned": "PINNED_PYTHON",
        "editable_self": "EDITABLE_SELF",
        "requirements": "REQUIREMENTS",
        "prefetch_mcp": "PREFETCH_MCP",
        "live_requirements": "LIVE_REQUIREMENTS",
        "verify_imports": "VERIFY_IMPORTS",
        "warmup_file": "WARMUP_FILE",
    }
    return (
        source
        + "\n"
        + "\n".join(f"{names[name]} = {value!r}" for name, value in settings.items())
    )


def _hook_source(plugin: Path) -> str:
    scripts = plugin / "scripts"
    return "\n".join(
        (scripts / name).read_text(encoding="utf-8")
        for name in ("install_skill_packages.py", "plugin_installer.py")
    )


def _mini_repo(root: Path) -> bap.PluginSpec:
    skills = root / "skills"
    agents = root / "agents"
    _write(
        skills / "neqsim-alpha" / "SKILL.md",
        "---\nname: neqsim-alpha\ndescription: A. USE WHEN: x\n"
        "requires:\n  python_packages: [numpy, 'requests>=2.28']\n"
        "required_packages: [python>=3.11]\n---\nbody\n",
    )
    _write(
        skills / "cat" / "neqsim-beta" / "SKILL.md",
        "---\nname: neqsim-beta\ndescription: B. USE WHEN: y\n"
        "required_skills:\n- neqsim-alpha\n---\nbody\n",
    )
    _write(skills / "cat" / "neqsim-beta" / "src" / "beta" / "__init__.py", "")
    _write(
        skills / "cat" / "neqsim-beta" / "src" / "beta" / "__pycache__" / "x.pyc", ""
    )
    # credential caches a live API run leaves behind must never be packaged
    _write(skills / "cat" / "neqsim-beta" / "token_cache.bin", "DPAPI")
    _write(skills / "cat" / "neqsim-beta" / "src" / "beta" / "token_cache.bin", "DPAPI")
    # setuptools output from `pip install <skill>` duplicates the package; never shipped
    _write(
        skills / "cat" / "neqsim-beta" / "build" / "lib" / "beta" / "__init__.py", ""
    )
    _write(skills / "cat" / "neqsim-beta" / "dist" / "beta-0.tar.gz", "")
    # live-path extras the way the skills repos declare them (offline-safe import,
    # API clients only in optional groups); one direct-URL spec, one duplicate
    _write(
        skills / "neqsim-alpha" / "pyproject.toml",
        "[project]\nname = 'alpha'\nversion = '0'\ndependencies = [\"stidapi\", \"requests>=2.28\"]\n"
        '[project.optional-dependencies]\ndev = ["pytest>=8.0"]\n',
    )
    _write(
        skills / "cat" / "neqsim-beta" / "pyproject.toml",
        '[project]\nname = \'beta\'\nversion = \'0\'\n'
        'dependencies = ["alpha", "beta>=99", "msal", "neqsim-skill-gamma"]\n'
        '[project.optional-dependencies]\ndev = ["pytest>=8.0"]\n'
        'live = [\n  "requests>=2.28",\n  "msal>=1.24",\n'
        '  "pypdm @ git+https://github.com/equinor/PyPDM.git",\n]\n'
        'network = ["pepr-client>=1.0.2"]\n',
    )
    _write(
        agents / "demo-agent" / "AGENT.md",
        "---\nname: demo-agent\ndescription: Demo agent.\nrequired_skills:\n- neqsim-alpha\n"
        "- neqsim-missing\n---\nbody\n",
    )
    _write(
        agents / "core.agent.md",
        "---\nname: core agent\ndescription: Core.\nrequired_skills: []\n---\nbody\n",
    )
    _write(root / "pyproject.toml", "[project]\nname='x'\nversion='0'\n")
    return bap.PluginSpec("demo", "Demo plugin", [skills], [agents], [], False, [root])


def _args(**overrides):
    base = dict(
        set_version=None,
        bump=None,
        check=False,
        python="",
        mcp_version="9.9.9",
        toolkit_ref=None,
    )
    base.update(overrides)
    return SimpleNamespace(**base)


class SkillLoadingBlockTest(unittest.TestCase):
    def test_frontmatter_only_skills_become_visible_in_body(self):
        text = (
            "---\nname: a\nrequired_skills:\n- neqsim-alpha\n"
            "context_skills:\n- neqsim-beta\n---\n# Purpose\nUse neqsim-alpha.\n"
        )
        out = bap.add_skill_loading_block(text)
        _, body = bap.af.split_frontmatter(out)
        self.assertTrue(body.startswith(bap.SKILL_BLOCK_HEADING))
        self.assertIn("Load before starting: `neqsim-alpha`.", body)
        self.assertIn("their topic: `neqsim-beta`.", body)
        self.assertTrue(body.rstrip().endswith("Use neqsim-alpha."))
        # context skills must not be promoted to required by the shared reader
        self.assertEqual(bap.af.extract_required_skills(out), ["neqsim-alpha"])
        self.assertEqual(bap.add_skill_loading_block(out), out)

    def test_body_that_names_every_skill_is_unchanged(self):
        text = (
            "---\nname: a\nrequired_skills:\n- neqsim-alpha\n---\n"
            "Loaded skills: neqsim-alpha\n"
        )
        self.assertEqual(bap.add_skill_loading_block(text), text)
        # a longer skill id must not count as a mention of a shorter one
        prefix = "---\nname: a\nrequired_skills:\n- neqsim-alpha\n---\nneqsim-alpha-x\n"
        self.assertIn(bap.SKILL_BLOCK_HEADING, bap.add_skill_loading_block(prefix))


class BuildPluginTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        self.spec = _mini_repo(self.root / "src")
        self.out = self.root / "out"

    def tearDown(self):
        self.tmp.cleanup()

    def _build(self, **kw):
        known = {n for n, _ in bap.iter_skills(self.spec.skills_roots)}
        return bap.build_plugin(self.spec, self.out, known, _args(**kw))

    def test_test_scratch_output_does_not_change_plugin_content(self):
        self.assertEqual(self._build()["errors"], [])
        scratch = self.spec.skills_roots[0] / "cat" / "neqsim-beta" / "tests" / "_out"
        _write(scratch / "chart.png", "generated chart")
        _write(scratch / "results.json", '{"result": 1}')
        result = self._build(check=True)
        self.assertEqual(result["errors"], [])
        self.assertFalse(result["changed"])
        self.assertFalse(
            (self.out / "demo" / "skills" / "neqsim-beta" / "tests" / "_out").exists()
        )

    def test_linter_caches_do_not_change_plugin_content(self):
        self.assertEqual(self._build()["errors"], [])
        skill = self.spec.skills_roots[0] / "cat" / "neqsim-beta"
        _write(skill / ".ruff_cache" / "0.15.6" / "1234", "cache")
        _write(
            skill / ".ruff_cache" / "CACHEDIR.TAG",
            "Signature: 8a477f597d28d172789f06886806bc55",
        )
        _write(skill / "src" / ".mypy_cache" / "3.12" / "beta.meta.json", "{}")
        result = self._build(check=True)
        self.assertEqual(result["errors"], [])
        self.assertFalse(result["changed"])

    def test_layout_and_manifest(self):
        result = self._build()
        self.assertEqual(result["errors"], [])
        plugin = self.out / "demo"
        manifest = json.loads((plugin / "plugin.json").read_text(encoding="utf-8"))
        self.assertEqual(manifest["$schema"], bap.PLUGIN_SCHEMA)
        self.assertEqual(manifest["name"], "demo")
        self.assertEqual(manifest["version"], "0.1.0")
        # skills flattened to skills/<name>, categories dropped, caches skipped
        self.assertTrue((plugin / "skills" / "neqsim-alpha" / "SKILL.md").exists())
        self.assertTrue(
            (
                plugin / "skills" / "neqsim-beta" / "src" / "beta" / "__init__.py"
            ).exists()
        )
        self.assertFalse(
            (
                plugin / "skills" / "neqsim-beta" / "src" / "beta" / "__pycache__"
            ).exists()
        )
        self.assertEqual(list(plugin.rglob("token_cache.bin")), [])
        self.assertFalse((plugin / "skills" / "neqsim-beta" / "build").exists())
        self.assertFalse((plugin / "skills" / "neqsim-beta" / "dist").exists())
        # agents rendered as kebab-case ids with frontmatter name == id
        agents_dir = plugin / "com.github.copilot" / "agents"
        self.assertTrue((agents_dir / "demo-agent.agent.md").exists())
        core = (agents_dir / "core.agent.md").read_text(encoding="utf-8")
        self.assertTrue(core.startswith("---\nname: core\n"))
        # hook + packaging files for the editable install
        hooks = json.loads(
            (plugin / "com.github.copilot" / "hooks" / "hooks.json").read_text()
        )
        entry = hooks["hooks"]["SessionStart"][0]
        self.assertIn("scripts/install_skill_packages.sh", entry["command"])
        self.assertIn("agent-plugins/*/*/*/demo", entry["command"])
        # Windows: whatever resolves the hooks.json ``windows`` string before running
        # it strips any literal ``$identifier`` token (not just ``${PLUGIN_ROOT}``),
        # mangling an inline ``-Command "..."`` script. The command must therefore
        # carry no literal ``$`` at all - the real script travels as a base64
        # (UTF-16LE) ``-EncodedCommand`` payload, decoded here for assertions.
        self.assertNotIn('-File "${PLUGIN_ROOT}', entry["windows"])
        self.assertNotIn("$", entry["windows"])
        match = re.search(r"-EncodedCommand (\S+)", entry["windows"])
        self.assertIsNotNone(match, entry["windows"])
        decoded = base64.b64decode(match.group(1)).decode("utf-16-le")
        self.assertIn("$env:PLUGIN_ROOT", decoded)
        self.assertIn("$env:CLAUDE_PLUGIN_ROOT", decoded)
        self.assertIn("-eq 'demo'", decoded)
        # The worker must be the .py: a Group Policy execution policy blocks an
        # unsigned .ps1 even under -ExecutionPolicy Bypass.
        self.assertIn("scripts/install_skill_packages.py", decoded)
        self.assertNotIn("install_skill_packages.ps1", decoded)
        # Python off PATH is still found; the Store alias stub is skipped.
        self.assertIn("-notlike '*\\WindowsApps\\*'", decoded)
        self.assertIn("Programs\\Python\\Python3*\\python.exe", decoded)
        self.assertNotIn("{{", decoded)
        scripts = plugin / "scripts"
        for name in (
            "install_skill_packages.sh",
            "install_skill_packages.ps1",
            "install_skill_packages.py",
            "plugin_installer.py",
            "java_locator.py",
        ):
            self.assertTrue((scripts / name).exists(), name)
        hook_py = _hook_source(plugin)
        # portable by default: nothing from the build machine is baked in
        self.assertIn("PINNED_PYTHON = ''", hook_py)
        self.assertNotIn(sys.executable, hook_py)
        self.assertIn('os.environ.get("NEQSIM_PYTHON")', hook_py)
        # the emitted hook is valid Python and installs in a detached worker
        compile(hook_py, "install_skill_packages.py", "exec")
        self.assertIn('"--run"', hook_py)
        self.assertIn("plugin-install", hook_py)
        self.assertTrue((plugin / "pyproject.toml").exists())
        self.assertEqual(result["skills"], 2)
        self.assertEqual(result["agents"], 2)

    def test_installer_runs_from_standalone_plugin_and_worker_uses_entrypoint(self):
        self.assertEqual(self._build()["errors"], [])
        plugin = self.out / "demo"
        script = plugin / "scripts" / "install_skill_packages.py"
        home = self.root / "home"
        state = home / ".neqsim" / "plugin-install" / "demo"
        state.mkdir(parents=True)
        (state / "installed_version").write_text(
            "0.1.0\n{}\n{}\n{}".format(
                REGISTRY_PYTHON, plugin.resolve(),
                json.loads((plugin / "BUILD_MANIFEST.json").read_text())["content_sha256"],
            ),
            encoding="utf-8",
        )
        (state / "install.lock").write_text("test", encoding="utf-8")
        env = os.environ.copy()
        env.update(
            HOME=str(home),
            USERPROFILE=str(home),
            PLUGIN_ROOT=str(plugin),
            NEQSIM_PYTHON=sys.executable,
        )
        result = subprocess.run(
            [sys.executable, "-S", str(script)],
            cwd=self.root,
            env=env,
            capture_output=True,
            text=True,
            check=True,
        )
        output = json.loads(result.stdout)
        self.assertIn(
            "Python package setup=pending or failed",
            output["hookSpecificOutput"]["additionalContext"],
        )
        # A completed registry and no active worker are both necessary for readiness.
        (state / "install.lock").unlink()
        runtime_checks = json.loads(
            (plugin / bap.SKILL_RUNTIME_CHECKS_FILE).read_text(encoding="utf-8")
        )["skills"]
        entries = {
            manifest.parent.name: {
                "interpreter": REGISTRY_PYTHON,
                "status": "ready",
                "packages": sorted(
                    p.parent.name
                    for p in (manifest.parent / "src").glob("*/__init__.py")
                ),
                "requirements": runtime_checks[manifest.parent.name]["requirements"],
                "required_skills": runtime_checks[manifest.parent.name][
                    "required_skills"
                ],
                "missing_skills": runtime_checks[manifest.parent.name]["missing_skills"],
            }
            for manifest in (plugin / "skills").rglob("SKILL.md")
        }
        (state / "skill-registry.json").write_text(
            json.dumps(
                {
                    "schema_version": 2,
                    "plugin": "demo",
                    "version": "0.1.0",
                    "plugin_root": str(plugin.absolute()),
                    "status": "ready",
                    "skills": entries,
                }
            ),
            encoding="utf-8",
        )
        verified = subprocess.run(
            [sys.executable, "-S", str(script)],
            cwd=self.root,
            env=env,
            capture_output=True,
            text=True,
            check=True,
        )
        self.assertIn(
            "Python package setup=verified",
            json.loads(verified.stdout)["hookSpecificOutput"]["additionalContext"],
        )
        inspect = (
            "import json, runpy, sys; "
            "sys.path.insert(0, sys.argv[1]); "
            "hook = runpy.run_path(sys.argv[2]); "
            "i = hook['installer']; "
            "print(json.dumps([i.EDITABLE_SELF, i.LIVE_REQUIREMENTS, "
            "i.REQUIREMENTS, i.PREFETCH_MCP]))"
        )
        configured = subprocess.run(
            [sys.executable, "-S", "-c", inspect, str(script.parent), str(script)],
            cwd=self.root,
            env=env,
            capture_output=True,
            text=True,
            check=True,
        )
        self.assertEqual(
            json.loads(configured.stdout), [True, "requirements-live.txt", [], False]
        )

        ns = {"__file__": str(plugin / "scripts" / "plugin_installer.py")}
        with mock.patch.dict(os.environ, {"PLUGIN_ROOT": str(plugin)}):
            exec(_installer_source(), ns)
        ns["state"] = state
        ns["lock"] = state / "install.lock"
        ns["registry"] = state / "skill-registry.json"
        ns["detached"] = mock.Mock()
        ns["spawn_worker"](sys.executable)
        worker_args = ns["detached"].call_args.args[0]
        self.assertEqual(
            worker_args[:3], [sys.executable, str(script.resolve()), "--run"]
        )
        self.assertEqual(worker_args[3], "--lock-token")
        self.assertEqual(worker_args[4], ns["current_worker_token"]())

    def test_runtime_checks_validate_frontmatter_requirements(self):
        skill = self.root / "example"
        _write(
            skill / "SKILL.md",
            "---\nname: example\n"
            "python_packages: ['requests>=2,<3', 'neqsim (>=3.29)', "
            "'neqsim 3.29 or later (for the mineral buffer)', "
            "'pypdm 1.7.4 on Python 3.11 / 1.8.0 on Python 3.12+']\n"
            "required_packages:\n"
            '- "numpy>=1; python_version >= \'3.11\'"\n'
            "---\n",
        )
        warnings = []
        checks = bap.skill_runtime_checks([skill], warnings=warnings)
        self.assertEqual(
            checks["example"]["requirements"],
            [
                "neqsim (>=3.29)",
                "numpy>=1; python_version >= '3.11'",
                "requests>=2,<3",
            ],
        )
        self.assertEqual(len(warnings), 2)
        self.assertTrue(
            all("example:" in warning and "not checked" in warning for warning in warnings)
        )

    def test_live_requirements_aggregated_and_installed_by_hook(self):
        result = self._build()
        self.assertEqual(result["errors"], [])
        plugin = self.out / "demo"
        req_file = plugin / bap.LIVE_REQUIREMENTS_FILE
        self.assertTrue(req_file.exists())
        lines = [
            line
            for line in req_file.read_text(encoding="utf-8").splitlines()
            if line and not line.startswith("#")
        ]
        # dependencies + live + network, dev excluded, the direct URL moved to the internal file,
        # the sibling skill 'alpha' dropped (the editable root install provides it), bare
        # 'msal' superseded by its specified form
        self.assertEqual(
            lines, ["msal>=1.24", "pepr-client>=1.0.2", "requests>=2.28", "stidapi"]
        )
        self.assertNotIn("pytest", req_file.read_text(encoding="utf-8"))
        internal = [
            line
            for line in (plugin / bap.INTERNAL_REQUIREMENTS_FILE)
            .read_text(encoding="utf-8")
            .splitlines()
            if line and not line.startswith("#")
        ]
        self.assertEqual(internal, ["pypdm @ git+https://github.com/equinor/PyPDM.git"])
        self.assertEqual(result["live_requirements"], 4)
        runtime_checks = json.loads(
            (plugin / bap.SKILL_RUNTIME_CHECKS_FILE).read_text(encoding="utf-8")
        )["skills"]
        self.assertEqual(runtime_checks["neqsim-beta"]["packages"], ["beta"])
        self.assertEqual(
            runtime_checks["neqsim-beta"]["requirements"],
            [
                "msal",
                "neqsim-skill-gamma",
                "numpy",
                "python>=3.11",
                "requests>=2.28",
                "stidapi",
            ],
        )
        self.assertEqual(
            runtime_checks["neqsim-beta"]["required_skills"], ["neqsim-alpha"]
        )
        self.assertEqual(runtime_checks["neqsim-beta"]["missing_skills"], [])
        self.assertNotIn(
            "pytest", " ".join(runtime_checks["neqsim-beta"]["requirements"])
        )
        hook_py = _hook_source(plugin)
        self.assertIn("LIVE_REQUIREMENTS = 'requirements-live.txt'", hook_py)
        self.assertIn("install_internal_requirements(python, out)", hook_py)
        self.assertIn("IMPORT_OK=", hook_py)
        compile(hook_py, "install_skill_packages.py", "exec")
        manifest = json.loads(
            (plugin / "BUILD_MANIFEST.json").read_text(encoding="utf-8")
        )
        self.assertEqual(manifest["live_requirements"], 4)
        self.assertTrue(
            all(not Path(source).is_absolute() for source in manifest["sources"])
        )

    def test_runtime_checks_skip_distributions_of_skills_bundled_elsewhere(self):
        skills = {
            name: path for name, path in bap.iter_skills(self.spec.skills_roots)
        }
        beta = skills["neqsim-beta"]
        bundled = self.root / "other" / "neqsim-cross"
        _write(
            bundled / "SKILL.md",
            "---\nname: neqsim-cross\ndescription: Cross.\n---\n",
        )
        _write(
            bundled / "pyproject.toml",
            "[project]\nname = 'neqsim-cross-dist'\nversion = '0'\n",
        )
        _write(bundled / "src" / "cross_package" / "__init__.py", "")
        pyproject = beta / "pyproject.toml"
        pyproject.write_text(
            pyproject.read_text(encoding="utf-8").replace(
                'dependencies = ["alpha",',
                'dependencies = ["alpha", "neqsim-cross-dist",',
            ),
            encoding="utf-8",
        )

        checks = bap.skill_runtime_checks([beta], [*skills.values(), bundled])[
            "neqsim-beta"
        ]
        self.assertNotIn("neqsim-cross-dist", checks["requirements"])
        self.assertIn("cross_package", checks["packages"])
        self.assertIn("neqsim-cross", checks["required_skills"])

    def test_core_plugin_has_no_live_requirements(self):
        spec = bap.PluginSpec(
            "core",
            "Core",
            self.spec.skills_roots,
            self.spec.agents_roots,
            [],
            False,
            [],
            pip_targets=[bap.VENDORED_TOOLKIT_REQUIREMENT],
        )
        known = {n for n, _ in bap.iter_skills(spec.skills_roots)}
        result = bap.build_plugin(spec, self.out, known, _args())
        self.assertEqual(result["errors"], [])
        self.assertFalse((self.out / "core" / bap.LIVE_REQUIREMENTS_FILE).exists())
        hook_py = _hook_source(self.out / "core")
        self.assertIn("LIVE_REQUIREMENTS = ''", hook_py)

    def test_windows_live_dependency_reaches_plugin_installer(self):
        skill = self.spec.skills_roots[0] / "cat" / "neqsim-beta"
        _write(
            skill / "pyproject.toml",
            "[project]\nname = 'beta'\nversion = '0'\ndependencies = []\n"
            "[project.optional-dependencies]\n"
            "live = [\"pywin32>=306; sys_platform == 'win32'\"]\n"
            "outlook = [\"pywin32>=306; sys_platform == 'win32'\"]\n",
        )
        result = self._build()
        self.assertEqual(result["errors"], [])
        plugin = self.out / "demo"
        requirements = (plugin / bap.LIVE_REQUIREMENTS_FILE).read_text(encoding="utf-8")
        self.assertEqual(requirements.count("pywin32>=306; sys_platform == 'win32'"), 1)
        hook = _hook_source(plugin)
        self.assertIn("LIVE_REQUIREMENTS = 'requirements-live.txt'", hook)
        self.assertIn('base + ["-r", str(req_file)]', hook)

    def test_vendored_toolkit(self):
        spec = bap.PluginSpec(
            "core",
            "Core",
            self.spec.skills_roots,
            self.spec.agents_roots,
            [bap.CORE_INSTRUCTIONS],
            False,
            [],
            pip_targets=[bap.VENDORED_TOOLKIT_REQUIREMENT],
        )
        known = {n for n, _ in bap.iter_skills(spec.skills_roots)}
        result = bap.build_plugin(spec, self.out, known, _args())
        self.assertEqual(result["errors"], [])
        toolkit = self.out / "core" / bap.TOOLKIT_SUBDIR
        self.assertTrue((toolkit / "pyproject.toml").exists())
        self.assertTrue((toolkit / "neqsim_cli.py").exists())
        self.assertTrue((toolkit / "setup_profiles.py").exists())
        self.assertTrue((toolkit / "docker_runtime.py").exists())
        self.assertTrue((toolkit / "neqsim_runner" / "__init__.py").exists())
        self.assertTrue(
            (toolkit / "task_template" / "step3_report" / "generate_report.py").exists()
        )
        self.assertFalse((toolkit / "test_new_task.py").exists())
        self.assertFalse((toolkit / "build_agent_plugin.py").exists())
        self.assertTrue((toolkit / "unisim_reader.py").exists())
        rule = (
            self.out
            / "core"
            / "com.github.copilot"
            / "rules"
            / "neqsim-calculation-routing.instructions.md"
        )
        self.assertIn("neqsim docker ensure --linux", rule.read_text(encoding="utf-8"))
        task_rule = (
            self.out
            / "core"
            / "com.github.copilot"
            / "rules"
            / "neqsim-task-solving.instructions.md"
        )
        self.assertIn("neqsim new-task", task_rule.read_text(encoding="utf-8"))
        hook_py = _hook_source(self.out / "core")
        self.assertIn("'${PLUGIN_ROOT}/toolkit'", hook_py)
        self.assertNotIn("git+https", hook_py)

    def test_toolkit_ref_switches_to_git_requirement(self):
        spec = bap.PluginSpec(
            "core",
            "Core",
            self.spec.skills_roots,
            self.spec.agents_roots,
            [],
            False,
            [],
            pip_targets=[bap.VENDORED_TOOLKIT_REQUIREMENT],
        )
        known = {n for n, _ in bap.iter_skills(spec.skills_roots)}
        result = bap.build_plugin(spec, self.out, known, _args(toolkit_ref="v9.9.9"))
        self.assertEqual(result["errors"], [])
        self.assertFalse((self.out / "core" / bap.TOOLKIT_SUBDIR).exists())
        hook_py = _hook_source(self.out / "core")
        self.assertIn("neqsim.git@v9.9.9#subdirectory=devtools", hook_py)

    def test_core_plugin_installs_and_verifies_neqsim_pypi_package(self):
        spec = bap.PluginSpec(
            "core",
            "Core",
            self.spec.skills_roots,
            self.spec.agents_roots,
            [],
            False,
            [],
            pip_targets=[bap.VENDORED_TOOLKIT_REQUIREMENT, "neqsim"],
            verify_imports=["neqsim", "neqsim_cli", "neqsim_runner"],
        )
        known = {n for n, _ in bap.iter_skills(spec.skills_roots)}
        result = bap.build_plugin(spec, self.out, known, _args())
        self.assertEqual(result["errors"], [])
        hook_py = _hook_source(self.out / "core")
        self.assertIn("'${PLUGIN_ROOT}/toolkit'", hook_py)
        self.assertIn("'neqsim'", hook_py)
        self.assertIn(
            "VERIFY_IMPORTS = ['neqsim', 'neqsim_cli', 'neqsim_runner']", hook_py
        )
        compile(hook_py, "install_skill_packages.py", "exec")

    def test_default_specs_core_plugin_verifies_neqsim(self):
        core = next(s for s in bap.default_specs() if s.name == "neqsim")
        self.assertIn("neqsim", core.pip_targets)
        self.assertEqual(core.verify_imports, ["neqsim", "neqsim_cli", "neqsim_runner"])

    def test_default_specs_enterprise_plugin_ships_access_rule(self):
        enterprise = next(
            s for s in bap.default_specs() if s.name == "neqsim-enterprise"
        )
        self.assertEqual([r.name for r in enterprise.rules_roots], ["plugin-rules"])
        rule = enterprise.rules_roots[0] / "enterprise-access.instructions.md"
        if not rule.is_file():
            self.skipTest("neqsim-enterprise-skills checkout not available")
        text = rule.read_text(encoding="utf-8")
        self.assertIn("enterprise_sso_auth login", text)
        self.assertIn("external system browser", text)

    def test_unresolved_required_skill_is_a_warning(self):
        result = self._build()
        self.assertTrue(any("neqsim-missing" in w for w in result["warnings"]))

    def test_only_keeps_skills_of_other_plugins_known(self):
        other_skills = self.root / "other" / "skills"
        _write(
            other_skills / "neqsim-missing" / "SKILL.md",
            "---\nname: neqsim-missing\ndescription: M. USE WHEN: z\n---\nbody\n",
        )
        other = bap.PluginSpec("other", "Other", [other_skills], [], [], False, [])
        specs, known = bap.select_specs([self.spec, other], ["demo"])
        self.assertEqual([s.name for s in specs], ["demo"])
        self.assertIn("neqsim-missing", known)
        result = bap.build_plugin(self.spec, self.out, known, _args())
        self.assertFalse(any("neqsim-missing" in w for w in result["warnings"]))

    def test_version_gate(self):
        self.assertEqual(self._build()["errors"], [])
        # unchanged -> no bump needed
        second = self._build()
        self.assertFalse(second["changed"])
        self.assertEqual(second["version"], "0.1.0")
        # change content without bump -> error, output untouched
        _write(
            self.root / "src" / "skills" / "neqsim-alpha" / "SKILL.md",
            "---\nname: neqsim-alpha\ndescription: A2. USE WHEN: x\n---\nbody\n",
        )
        third = self._build()
        self.assertTrue(any("not bumped" in e for e in third["errors"]))
        manifest = json.loads(
            (self.out / "demo" / "plugin.json").read_text(encoding="utf-8")
        )
        self.assertEqual(manifest["version"], "0.1.0")
        # bump -> accepted
        fourth = self._build(bump="minor")
        self.assertEqual(fourth["errors"], [])
        self.assertEqual(fourth["version"], "0.2.0")

    def test_skill_dir_name_mismatch_is_error(self):
        _write(
            self.root / "src" / "skills" / "wrong-dir" / "SKILL.md",
            "---\nname: neqsim-gamma\ndescription: G. USE WHEN: z\n---\nbody\n",
        )
        result = self._build()
        self.assertTrue(any("wrong-dir" in e for e in result["errors"]))
        self.assertFalse((self.out / "demo").exists())

    def test_mcp_plugin_tracks_latest_and_prefetches(self):
        spec = bap.PluginSpec(
            "core",
            "Core",
            self.spec.skills_roots,
            self.spec.agents_roots,
            [],
            True,
            [],
            pip_targets=[bap.VENDORED_TOOLKIT_REQUIREMENT],
        )
        known = {n for n, _ in bap.iter_skills(spec.skills_roots)}
        result = bap.build_plugin(
            spec, self.out, known, _args(mcp_version=bap.MCP_LATEST)
        )
        self.assertEqual(result["errors"], [])
        plugin = self.out / "core"
        self.assertTrue((plugin / "mcp.json").exists())
        self.assertTrue((plugin / "servers" / "NeqsimMcpLauncher.java").exists())
        props = (plugin / "servers" / "neqsim-mcp-server.properties").read_text(
            encoding="utf-8"
        )
        self.assertIn("version=latest\n", props)
        # a tracked build must not carry a fixed jar name the launcher would trust
        self.assertNotIn("jar=", props)
        self.assertNotIn("download=", props)
        hook_py = _hook_source(plugin)
        compile(hook_py, "install_skill_packages.py", "exec")
        self.assertIn("PREFETCH_MCP = True", hook_py)
        self.assertIn('"--prefetch"', hook_py)
        self.assertIn("latest-release.txt", hook_py)
        # offline bundle: wheelhouse first, package index as fallback
        self.assertIn('"--no-index", "--find-links"', hook_py)
        self.assertIn('root / "wheels"', hook_py)

    def test_mcp_plugin_pinned_version(self):
        errors = []
        staging = self.out / "pinned"
        staging.mkdir(parents=True)
        bap.write_mcp(staging, "3.21.0", errors)
        self.assertEqual(errors, [])
        props = (staging / "servers" / "neqsim-mcp-server.properties").read_text(
            encoding="utf-8"
        )
        self.assertIn("version=3.21.0\n", props)
        self.assertIn("jar=neqsim-mcp-server-3.21.0-runner.jar\n", props)
        self.assertIn(
            "download=https://github.com/equinor/neqsim/releases/download/v3.21.0/\n",
            props,
        )

    def test_hook_without_mcp_has_prefetch_disabled(self):
        self._build()
        hook_py = _hook_source(self.out / "demo")
        self.assertIn("PREFETCH_MCP = False", hook_py)

    def test_hook_children_never_open_console_windows(self):
        # A console-less (DETACHED_PROCESS) worker makes Windows pop up a window for every
        # pip/python/java child; the worker needs a hidden console and children CREATE_NO_WINDOW.
        self._build()
        hook_py = _hook_source(self.out / "demo")
        self.assertIn("NO_WINDOW = 0x08000000", hook_py)
        self.assertNotIn("0x00000008", hook_py)
        runs = re.findall(
            r"subprocess\.run\((?:[^()]|\([^()]*\))*\)", hook_py, re.DOTALL
        )
        self.assertTrue(runs)
        for call in runs:
            self.assertIn("creationflags=NO_WINDOW", call)


class HookJavaResolutionTest(unittest.TestCase):
    """The hook must find a JDK 21+ even when an old ``java`` is first on PATH.

    Regression for two Equinor installs where JDK 8 (Oracle javapath / Software
    Center) shadowed a Temurin 21+/25: ``java NeqsimMcpLauncher.java`` failed before
    the launcher's own version check, so the MCP server never started and no
    ``neqsim_*`` tools appeared - with nothing in chat to say why.
    """

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        self.jdk8 = self._fake_jdk("jdk1.8.0_392", "1.8.0_392")
        self.jdk21 = self._fake_jdk("jdk-21.0.4+7-hotspot", "21.0.4")
        self.jdk25 = self._fake_jdk("jdk-25.0.4.7-hotspot", "25.0.4")
        # Render the hook and load its functions without running main().
        src = _installer_source(
            pinned="",
            editable_self=False,
            requirements=[],
            prefetch_mcp=True,
            live_requirements="",
            verify_imports=[],
            warmup_file="",
        )
        (self.root / "plugin.json").write_text(
            '{"name": "neqsim", "version": "0"}', encoding="utf-8"
        )
        (self.root / "servers").mkdir()
        (self.root / "servers" / "NeqsimMcpLauncher.java").write_text(
            "// stub", encoding="utf-8"
        )
        self.launcher = str(self.root / "servers" / "NeqsimMcpLauncher.java")
        self.ns = {"__file__": str(self.root / "scripts" / "install_skill_packages.py")}
        self._env = dict(os.environ)
        os.environ["PLUGIN_ROOT"] = str(self.root)
        os.environ.pop("JAVA_HOME", None)
        os.environ.pop("NEQSIM_MCP_JAVA", None)
        self._locator_patches = (
            mock.patch.object(jl, "_java_home_from_path", return_value=None),
            mock.patch.object(
                jl,
                "_glob_roots",
                return_value=[(str(self.root / "jdks" / "*"), "test location")],
            ),
            mock.patch.object(jl, "_registry_java_homes", return_value=[]),
            mock.patch.object(
                jl,
                "_major_from_java_binary",
                side_effect=lambda home, **kwargs: jl._major_from_release_file(home),
            ),
            mock.patch.object(
                jl,
                "_major_from_javac_binary",
                side_effect=lambda home, **kwargs: jl._major_from_release_file(home),
            ),
        )
        for patcher in self._locator_patches:
            patcher.start()
            self.addCleanup(patcher.stop)
        exec(src.replace("sys.exit(main())", ""), self.ns)
        self.ns["state"] = self.root / "state"
        self.ns["mcp_log"] = self.root / "state" / "mcp-prefetch.log"
        # Behave like VS Code < 1.141 (no ${PLUGIN_ROOT} expansion) unless a test says otherwise.
        self.ns["vscode_version"] = lambda: (1, 138)
        os.environ.pop("NEQSIM_SKIP_USER_MCP", None)

    def test_user_mcp_json_untouched_when_vscode_expands_plugin_root(self):
        """VS Code 1.141+ resolves ${PLUGIN_ROOT}; writing the user mcp.json would only
        trigger its 'migrate legacy MCP server' prompt."""
        user = self.root / "User"
        user.mkdir()
        mcp = user / "mcp.json"
        self.ns["vscode_user_mcp_files"] = lambda: [mcp]
        java25 = str(self._java(self.jdk25))
        for version in ((1, 141), (1, 144), (2, 0)):
            self.ns["vscode_version"] = lambda v=version: v
            self.assertEqual(self.ns["ensure_mcp_entry"](java25, 25), ([], []))
            self.assertFalse(mcp.exists())
        self.ns["vscode_version"] = lambda: (1, 140)
        self.assertEqual(self.ns["ensure_mcp_entry"](java25, 25), ([str(mcp)], []))
        mcp.unlink()
        self.ns["vscode_version"] = lambda: None
        self.assertEqual(self.ns["ensure_mcp_entry"](java25, 25), ([str(mcp)], []))
        mcp.unlink()
        os.environ["NEQSIM_SKIP_USER_MCP"] = "1"
        self.assertEqual(self.ns["ensure_mcp_entry"](java25, 25), ([], []))
        self.assertFalse(mcp.exists())

    def test_registry_jdk_found_without_path_or_java_home(self):
        """An MSI-installed JDK is found from the registry when PATH and JAVA_HOME are unset."""
        tree = {
            (2, "SOFTWARE\\Eclipse Adoptium\\JDK"): (["21.0.4.7"], {}),
            (2, "SOFTWARE\\Eclipse Adoptium\\JDK\\21.0.4.7"): (["hotspot"], {}),
            (2, "SOFTWARE\\Eclipse Adoptium\\JDK\\21.0.4.7\\hotspot"): (["MSI"], {}),
            (2, "SOFTWARE\\Eclipse Adoptium\\JDK\\21.0.4.7\\hotspot\\MSI"): (
                [],
                {"Path": str(self.jdk21)},
            ),
        }

        class Handle:
            def __init__(self, node):
                self.node = node

            def Close(self):
                return None

        def open_key(hive, key, *args):
            if (hive, key) not in tree:
                raise OSError(key)
            return Handle(tree[(hive, key)])

        def query_value(handle, name):
            if name not in handle.node[1]:
                raise OSError(name)
            return handle.node[1][name], 1

        def enum_key(handle, index):
            if index >= len(handle.node[0]):
                raise OSError(index)
            return handle.node[0][index]

        fake = SimpleNamespace(
            HKEY_CURRENT_USER=1,
            HKEY_LOCAL_MACHINE=2,
            KEY_READ=1,
            OpenKey=open_key,
            QueryValueEx=query_value,
            EnumKey=enum_key,
        )
        self._locator_patches[2].stop()
        with (
            mock.patch.object(jl, "_IS_WINDOWS", True),
            mock.patch.dict(sys.modules, {"winreg": fake}),
        ):
            found = jl._registry_java_homes()
        self.assertEqual(found, [str(self.jdk21)])

    def test_no_usable_jdk_gives_chat_warning(self):
        self._path_first(self.jdk8)
        with mock.patch.object(jl, "_glob_roots", return_value=[]):
            started, note = self.ns["prefetch_mcp"]()
        self.assertFalse(started)
        self.assertIn("needs a JDK 21+", note)
        self.assertIn("Java 8", note)
        self.assertIn("neqsim_* tools will not appear", note)

    def test_startup_lists_candidates_and_asks_before_setting_java_home(self):
        self.ns["vscode_user_mcp_files"] = lambda: []
        started, note = self.ns["prefetch_mcp"]()
        self.assertFalse(started)
        self.assertIn(str(self.jdk21), note)
        self.assertIn(str(self.jdk25), note)
        self.assertIn("Selected for NeqSim MCP", note)
        self.assertIn("ask /neqsim-setup", note)
        self.assertIn("No environment setting was changed", note)
        self.assertNotIn("JAVA_HOME", os.environ)

    def tearDown(self):
        os.environ.clear()
        os.environ.update(self._env)
        self.tmp.cleanup()

    def _fake_jdk(self, folder: str, java_version: str) -> Path:
        home = self.root / "jdks" / folder
        (home / "bin").mkdir(parents=True)
        java = home / "bin" / ("java.exe" if os.name == "nt" else "java")
        java.write_bytes(b"")
        java.chmod(0o755)  # shutil.which() skips non-executable files on POSIX
        javac = home / "bin" / ("javac.exe" if os.name == "nt" else "javac")
        javac.write_bytes(b"")
        javac.chmod(0o755)
        if os.name == "nt":
            library = home / "bin" / "server" / "jvm.dll"
        elif sys.platform == "darwin":
            library = home / "lib" / "server" / "libjvm.dylib"
        else:
            library = home / "lib" / "server" / "libjvm.so"
        library.parent.mkdir(parents=True)
        library.write_bytes(b"")
        (home / "release").write_text(
            f'JAVA_VERSION="{java_version}"\n', encoding="utf-8"
        )
        return home

    def _java(self, home: Path) -> Path:
        return home / "bin" / ("java.exe" if os.name == "nt" else "java")

    def _path_first(self, home: Path) -> None:
        os.environ["PATH"] = str(home / "bin") + os.pathsep + self._env.get("PATH", "")

    def test_java_major_from_release_file(self):
        self.assertEqual(self.ns["java_major"](self._java(self.jdk8)), 8)
        self.assertEqual(self.ns["java_major"](self._java(self.jdk21)), 21)
        self.assertEqual(self.ns["java_major"](self._java(self.jdk25)), 25)

    def test_java8_on_path_falls_back_to_newest_installed_jdk(self):
        self._path_first(self.jdk8)
        java, major, path_java, path_major = self.ns["find_mcp_java"]()
        self.assertEqual(path_major, 8)
        self.assertEqual(Path(path_java).parent.parent.resolve(), self.jdk8.resolve())
        self.assertEqual(major, 25)
        self.assertEqual(Path(java), self._java(self.jdk25))

    def test_explicit_choice_wins_over_newer_installed(self):
        self._path_first(self.jdk8)
        os.environ["JAVA_HOME"] = str(self.jdk21)
        java, major, _, _ = self.ns["find_mcp_java"]()
        self.assertEqual((Path(java), major), (self._java(self.jdk21), 21))
        os.environ["NEQSIM_MCP_JAVA"] = str(self.jdk25)
        java, major, _, _ = self.ns["find_mcp_java"]()
        self.assertEqual((Path(java).resolve(), major), (self._java(self.jdk25).resolve(), 25))

    def test_explicit_symlink_to_java_selects_its_jdk(self):
        link = self.root / "java-link"
        try:
            link.symlink_to(self._java(self.jdk21))
        except OSError:
            self.skipTest("symlink creation unavailable")
        os.environ["NEQSIM_MCP_JAVA"] = str(link)
        java, major, _, _ = self.ns["find_mcp_java"]()
        self.assertEqual((Path(java).resolve(), major), (self._java(self.jdk21).resolve(), 21))

    def test_runtime_on_path_and_existing_runtime_are_replaced(self):
        runtime = self._fake_jdk("runtime-21", "21")
        (runtime / "bin" / ("javac.exe" if os.name == "nt" else "javac")).unlink()
        self._path_first(runtime)
        mcp = self.root / "User" / "mcp.json"
        mcp.parent.mkdir()
        self.ns["vscode_user_mcp_files"] = lambda: [mcp]
        self.ns["mcp_needs_prefetch"] = lambda: False
        self.ns["prefetch_mcp"]()
        cfg = json.loads(mcp.read_text(encoding="utf-8"))
        self.assertEqual(cfg["servers"]["neqsim"]["command"], str(self._java(self.jdk25)))
        cfg["servers"]["neqsim"]["command"] = str(self.jdk21 / "bin" / "missing-java")
        mcp.write_text(json.dumps(cfg), encoding="utf-8")
        self.ns["prefetch_mcp"]()
        cfg = json.loads(mcp.read_text(encoding="utf-8"))
        self.assertEqual(cfg["servers"]["neqsim"]["command"], str(self._java(self.jdk25)))
        cfg["servers"]["neqsim"]["command"] = str(self._java(runtime))
        mcp.write_text(json.dumps(cfg), encoding="utf-8")
        self.ns["prefetch_mcp"]()
        cfg = json.loads(mcp.read_text(encoding="utf-8"))
        self.assertEqual(cfg["servers"]["neqsim"]["command"], str(self._java(self.jdk25)))

    def test_skipped_registration_supplies_actionable_server_setting(self):
        self._path_first(self.jdk8)
        self.ns["mcp_needs_prefetch"] = lambda: False
        for use_opt_out in (False, True):
            self.ns["vscode_version"] = lambda: (1, 138) if use_opt_out else (1, 141)
            if use_opt_out:
                os.environ["NEQSIM_SKIP_USER_MCP"] = "1"
            _, note = self.ns["prefetch_mcp"]()
            self.assertIn("VS Code user mcp.json", note)
            self.assertIn(json.dumps(str(self._java(self.jdk25))), note)
            self.assertIn("neqsim-standalone", note)

    def test_pins_own_mcp_entry_only_when_bare_java_is_unusable(self):
        mcp = self.root / "User" / "mcp.json"
        mcp.parent.mkdir()
        cfg = {
            "servers": {
                "neqsim": {"type": "stdio", "command": "java", "args": [self.launcher]},
                "other": {"type": "stdio", "command": "java", "args": ["x.py"]},
            },
            "inputs": [],
        }
        mcp.write_text(json.dumps(cfg), encoding="utf-8")
        self.ns["vscode_user_mcp_files"] = lambda: [mcp]
        java25 = str(self._java(self.jdk25))
        ensure = self.ns["ensure_mcp_entry"]
        # PATH java is fine: a bare "java" entry is left untouched
        self.assertEqual(ensure(java25, 21), ([], []))
        # PATH java is Java 8: our entry is pinned, the foreign one is not
        self.assertEqual(ensure(java25, 8), ([], [str(mcp)]))
        patched = json.loads(mcp.read_text(encoding="utf-8"))
        self.assertEqual(patched["servers"]["neqsim"]["command"], java25)
        self.assertEqual(patched["servers"]["other"]["command"], "java")
        self.assertTrue(mcp.with_suffix(".json.bak").is_file())
        self.assertEqual(ensure(java25, 8), ([], []))  # idempotent
        # a pinned JDK that was upgraded/removed (folder renamed) is re-pinned
        patched["servers"]["neqsim"]["command"] = str(
            self.root / "gone" / "bin" / "java.exe"
        )
        mcp.write_text(json.dumps(patched), encoding="utf-8")
        self.assertEqual(ensure(java25, 8), ([], [str(mcp)]))
        # a launcher path from a moved/reinstalled plugin is re-pointed at this plugin
        patched["servers"]["neqsim"]["args"] = [
            str(self.root / "old-plugin" / "servers" / "NeqsimMcpLauncher.java")
        ]
        mcp.write_text(json.dumps(patched), encoding="utf-8")
        self.assertEqual(ensure(java25, 25), ([], [str(mcp)]))
        self.assertEqual(
            json.loads(mcp.read_text(encoding="utf-8"))["servers"]["neqsim"]["args"],
            [self.launcher],
        )
        # a foreign 'neqsim' server (not the plugin launcher) is never modified
        mcp.write_text(
            json.dumps(
                {"servers": {"neqsim": {"command": "java", "args": ["mine.jar"]}}}
            ),
            encoding="utf-8",
        )
        self.assertEqual(ensure(java25, 8), ([], []))

    def test_registers_missing_entry_with_absolute_launcher(self):
        """VS Code does not expand ${PLUGIN_ROOT} (microsoft/vscode#336882): the plugin's own
        mcp.json entry dies with 'Could not find or load main class ${PLUGIN_ROOT}.servers...',
        so the hook must register a working absolute-path entry itself."""
        user = self.root / "User"
        user.mkdir()
        mcp = user / "mcp.json"
        self.ns["vscode_user_mcp_files"] = lambda: [mcp]
        self.ns["mcp_needs_prefetch"] = lambda: False
        java25 = str(self._java(self.jdk25))
        # no mcp.json at all, PATH java fine -> portable bare java + absolute launcher
        self.assertEqual(self.ns["ensure_mcp_entry"](java25, 25), ([str(mcp)], []))
        cfg = json.loads(mcp.read_text(encoding="utf-8"))
        self.assertEqual(
            cfg["servers"]["neqsim"],
            {"type": "stdio", "command": "java", "args": [self.launcher]},
        )
        self.assertEqual(cfg["inputs"], [])
        # existing file with other servers, PATH java is Java 8 -> created with the pinned JDK
        mcp.write_text(
            json.dumps(
                {"servers": {"maintenance-api": {"type": "http", "url": "https://x"}}}
            ),
            encoding="utf-8",
        )
        self._path_first(self.jdk8)
        started, note = self.ns["prefetch_mcp"]()
        cfg = json.loads(mcp.read_text(encoding="utf-8"))
        self.assertEqual(cfg["servers"]["neqsim"]["command"], java25)
        self.assertEqual(cfg["servers"]["neqsim"]["args"], [self.launcher])
        self.assertIn("maintenance-api", cfg["servers"])
        self.assertIn("registered in", note)
        self.assertIn("${PLUGIN_ROOT}", note)
        self.assertIn("JDK 25", note)
        self.assertIn("Start a new chat", note)
        # JSONC (comments) is left alone rather than destroyed
        mcp.write_text('{\n  // my servers\n  "servers": {}\n}\n', encoding="utf-8")
        self.assertEqual(self.ns["ensure_mcp_entry"](java25, 25), ([], []))

    def test_prefetch_with_java8_on_path_reports_the_pin(self):
        self._path_first(self.jdk8)
        mcp = self.root / "User" / "mcp.json"
        mcp.parent.mkdir()
        mcp.write_text(
            json.dumps(
                {"servers": {"neqsim": {"command": "java", "args": [self.launcher]}}}
            ),
            encoding="utf-8",
        )
        self.ns["vscode_user_mcp_files"] = lambda: [mcp]
        self.ns["mcp_needs_prefetch"] = lambda: False
        started, note = self.ns["prefetch_mcp"]()
        self.assertFalse(started)
        self.assertIn("was pinned to the JDK 25", note)
        self.assertIn("Start a new chat", note)
        self.assertEqual(
            json.loads(mcp.read_text(encoding="utf-8"))["servers"]["neqsim"]["command"],
            str(self._java(self.jdk25)),
        )
        log = (self.root / "state" / "mcp-prefetch.log").read_text(encoding="utf-8")
        self.assertIn("java:", log)

    def test_java_note_shown_once_per_finding(self):
        self.assertTrue(self.ns["java_note_is_new"]("A"))
        self.assertFalse(self.ns["java_note_is_new"]("A"))
        self.assertTrue(self.ns["java_note_is_new"]("B"))
        self.assertFalse(self.ns["java_note_is_new"](None))
        self.assertTrue(
            self.ns["java_note_is_new"]("B")
        )  # relapse after a healthy session


class HookPythonSelectionTest(unittest.TestCase):
    """The hook must not install into an interpreter older than the toolkit supports."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        _write(self.root / "plugin.json", '{"name": "neqsim", "version": "0"}')
        self.env = mock.patch.dict(os.environ, {"PLUGIN_ROOT": str(self.root)})
        self.env.start()
        os.environ.pop("NEQSIM_PYTHON", None)
        src = _installer_source(
            pinned="",
            editable_self=False,
            requirements=[],
            prefetch_mcp=False,
            live_requirements="",
            verify_imports=[],
            warmup_file="",
        )
        self.ns = {"__file__": str(self.root / "scripts" / "install_skill_packages.py")}
        exec(src.replace("sys.exit(main())", ""), self.ns)

    def tearDown(self):
        self.env.stop()
        self.tmp.cleanup()

    def test_floor_is_python_311_with_no_upper_limit(self):
        """MIN_PYTHON is 3.11 and newer interpreters are never rejected."""
        self.assertEqual(self.ns["MIN_PYTHON"], (3, 11))
        self.assertGreaterEqual(max(self.ns["PREFERRED_MINORS"]), 15)

    def test_current_interpreter_is_kept_when_new_enough(self):
        """A 3.11+ default interpreter is returned without searching for alternatives."""
        self.ns["MIN_PYTHON"] = tuple(sys.version_info[:2])
        self.ns["alternate_pythons"] = mock.Mock(
            side_effect=AssertionError("no search needed")
        )
        self.assertEqual(self.ns["pick_python"](), sys.executable)

    def test_old_default_falls_back_to_newer_interpreter(self):
        """A too-old default interpreter is skipped for a versioned one that is new enough."""
        newer = str(Path(sys.executable).resolve())
        self.ns["MIN_PYTHON"] = (sys.version_info[0], sys.version_info[1] + 1)
        self.ns["alternate_pythons"] = lambda: iter([newer])
        self.ns["python_version"] = lambda python: (
            (sys.version_info[0], sys.version_info[1])
            if python == sys.executable
            else (sys.version_info[0], sys.version_info[1] + 1)
        )
        self.assertEqual(self.ns["pick_python"](), newer)

    def test_no_new_enough_interpreter_returns_default_for_the_log(self):
        """When nothing qualifies the default is returned so pip's real error is logged."""
        self.ns["MIN_PYTHON"] = (3, 99)
        self.ns["alternate_pythons"] = lambda: iter(())
        self.assertEqual(self.ns["pick_python"](), sys.executable)

    def test_explicit_neqsim_python_is_always_honoured(self):
        """NEQSIM_PYTHON wins even when it is older than MIN_PYTHON."""
        with mock.patch.dict(os.environ, {"NEQSIM_PYTHON": sys.executable}):
            self.ns["MIN_PYTHON"] = (3, 99)
            self.assertEqual(self.ns["pick_python"](), sys.executable)


class SessionWarmupTest(unittest.TestCase):
    """Skill-declared background warm-ups: collection at build time, detached start in the hook."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)

    def tearDown(self):
        self.tmp.cleanup()

    def _skill(self, name, payload):
        path = self.root / name
        path.mkdir()
        _write(
            path / bap.SESSION_WARMUP_FILE,
            payload if isinstance(payload, str) else json.dumps(payload),
        )
        return path

    def test_collects_valid_entries_once_and_reports_invalid_ones(self):
        good = {
            "module": "pkg.auth",
            "args": ["warm", "--quiet"],
            "min_interval_minutes": 20,
        }
        dirs = [
            self._skill("a", good),
            self._skill("b", good),
            self._skill("c", {"module": "bad name; rm", "args": []}),
            self._skill("d", {"module": "ok", "args": [1]}),
            self._skill("e", {"module": "ok", "args": [], "min_interval_minutes": 0}),
            self._skill("f", "not json"),
            self.root,
        ]
        errors: list = []
        entries = bap.collect_session_warmups(dirs, errors)
        self.assertEqual(entries, [good])
        self.assertEqual(len(errors), 4)

    def test_no_declared_warmup_writes_no_file(self):
        dest = self.root / "out"
        dest.mkdir()
        self.assertEqual(bap.write_session_warmups(dest, [self.root]), 0)
        self.assertFalse((dest / bap.WARMUP_PLUGIN_FILE).exists())

    def _hook(self, warmup_file="session-warmup.json"):
        plugin = self.root / "plugin"
        plugin.mkdir(exist_ok=True)
        _write(plugin / "plugin.json", '{"name":"p","version":"1"}')
        src = _installer_source(
            pinned="",
            editable_self=False,
            requirements=[],
            prefetch_mcp=False,
            live_requirements="",
            verify_imports=[],
            warmup_file=warmup_file,
        )
        ns = {"__file__": str(plugin / "scripts" / "install_skill_packages.py")}
        with mock.patch.dict(os.environ, {"PLUGIN_ROOT": str(plugin)}):
            exec(src.replace("sys.exit(main())", ""), ns)
        ns["state"] = self.root / "state"
        ns["detached"] = mock.Mock()
        return plugin, ns

    def test_hook_starts_each_warmup_detached_and_throttles(self):
        plugin, ns = self._hook()
        _write(
            plugin / "session-warmup.json",
            json.dumps(
                [
                    {
                        "module": "pkg.auth",
                        "args": ["warm", "--quiet"],
                        "min_interval_minutes": 20,
                    }
                ]
            ),
        )
        self.assertEqual(ns["run_warmups"]("py"), 1)
        cmd = ns["detached"].call_args[0][0]
        self.assertEqual(cmd, ["py", "-m", "pkg.auth", "warm", "--quiet"])
        self.assertEqual(ns["run_warmups"]("py"), 0)
        mark = ns["state"] / "warmup-pkg.auth.stamp"
        old = mark.stat().st_mtime - 21 * 60
        os.utime(str(mark), (old, old))
        self.assertEqual(ns["run_warmups"]("py"), 1)

    def test_hook_never_raises_and_skips_unsafe_entries(self):
        plugin, ns = self._hook()
        self.assertEqual(ns["run_warmups"]("py"), 0)  # file missing
        _write(plugin / "session-warmup.json", "{broken")
        self.assertEqual(ns["run_warmups"]("py"), 0)
        _write(
            plugin / "session-warmup.json",
            json.dumps([{"module": "x; calc", "args": []}, {"args": []}, "text"]),
        )
        self.assertEqual(ns["run_warmups"]("py"), 0)
        ns["detached"].assert_not_called()
        ns["detached"].side_effect = OSError("no")
        _write(
            plugin / "session-warmup.json",
            json.dumps([{"module": "ok.mod", "args": []}]),
        )
        self.assertEqual(ns["run_warmups"]("py"), 0)

    def test_hook_without_warmup_file_or_python_does_nothing(self):
        _plugin, ns = self._hook(warmup_file="")
        self.assertEqual(ns["run_warmups"]("py"), 0)
        _plugin2, ns2 = self._hook()
        self.assertEqual(ns2["run_warmups"](None), 0)


class HookPluginOnlyTest(unittest.TestCase):
    """Exercise the generated hook without a checkout, pip installs or network access."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name) / "plugin with spaces"
        self.root.mkdir()
        _write(self.root / "plugin.json", '{"name":"neqsim","version":"1.0.0"}')
        self.env = mock.patch.dict(os.environ, {"PLUGIN_ROOT": str(self.root)})
        self.env.start()
        src = _installer_source(
            pinned="",
            editable_self=False,
            requirements=[],
            prefetch_mcp=False,
            live_requirements="",
            verify_imports=["json"],
            warmup_file="",
        )
        self.ns = {"__file__": str(self.root / "scripts" / "install_skill_packages.py")}
        exec(src.replace("sys.exit(main())", ""), self.ns)
        state = self.root / "state" / "neqsim"
        state.mkdir(parents=True)
        for name, filename in (
            ("state", ""),
            ("stamp", "installed_version"),
            ("lock", "install.lock"),
            ("log", "install.log"),
            ("registry", "skill-registry.json"),
        ):
            self.ns[name] = state / filename
        self.ns["pick_python"] = lambda: sys.executable
        self.ns["spawn_worker"] = mock.Mock()
        self.ns["java_note_is_new"] = lambda note: False
        self.ns["detached"] = mock.Mock()
        self.addCleanup(self.tmp.cleanup)
        self.addCleanup(self.env.stop)

    def test_windows_long_path_formats_drive_and_unc_paths(self):
        windows_long_path = self.ns["windows_long_path"]
        self.assertEqual(
            windows_long_path(r"C:\plugins\skills", is_windows=True),
            r"\\?\C:\plugins\skills",
        )
        self.assertEqual(
            windows_long_path(r"\\server\share\plugins", is_windows=True),
            r"\\?\UNC\server\share\plugins",
        )
        self.assertEqual(
            windows_long_path(r"\\?\C:\plugins", is_windows=True),
            r"\\?\C:\plugins",
        )

    def _long_source(self, prefix):
        source = self.root
        for index in range(3):
            source = source / ("{}{}_".format(prefix, index) + "x" * 80)
        if os.name == "nt":
            # Create and remove the fixture even when Windows MAX_PATH is enforced.
            extended = Path(self.ns["windows_long_path"](source))
            extended.mkdir(parents=True)
            self.addCleanup(shutil.rmtree, extended.parents[1])
        else:
            self.ns["IS_WINDOWS"] = True
            self.ns["windows_long_path"] = lambda path, is_windows=None: os.fspath(path)
        self.ns["root"] = source
        return Path(self.ns["windows_long_path"](source))

    def test_windows_staging_shortens_skill_paths_and_fails_closed(self):
        source = self._long_source("segment")
        package = source / "skills" / "sample-skill" / "src" / "sample_package"
        for name, contents in (
            ("setup.py", "from setuptools import setup\n"),
            ("pyproject.toml", "[build-system]\n"),
            ("README.md", "staging test\n"),
            ("skills/sample-skill/SKILL.md", "test skill\n"),
            ("skills/sample-skill/src/sample_package/__init__.py", ""),
            (
                "skills/sample-skill/src/sample_package/submodules/long_path.py",
                "VALUE = 1\n",
            ),
        ):
            _write(source / name, contents)
        self.assertGreaterEqual(len(str(package / "submodules" / "long_path.py")), 260)

        staged = self.ns["staged_source"](self.ns["root"], "project", project=True)
        staged_module = (
            staged
            / "skills"
            / "sample-skill"
            / "src"
            / "sample_package"
            / "submodules"
            / "long_path.py"
        )
        self.assertLess(len(str(staged_module)), 260)
        self.assertEqual(staged_module.read_text(encoding="utf-8"), "VALUE = 1\n")
        self.assertEqual(self.ns["package_source_root"](), staged)
        self.assertEqual(self.ns["skill_packages"](), ["sample_package"])

        self.ns["EDITABLE_SELF"] = True
        self.ns["REQUIREMENTS"] = []
        self.ns["skill_packages"] = lambda: []
        with mock.patch.object(
            self.ns["subprocess"],
            "run",
            side_effect=AssertionError("empty inventory must not invoke pip"),
        ):
            self.assertEqual(self.ns["install_packages"](sys.executable), 1)
        self.assertIn(
            "no skill package inventory found",
            self.ns["log"].read_text(encoding="utf-8"),
        )

    def test_windows_core_toolkit_target_uses_staged_source(self):
        source = self._long_source("toolkit-segment")
        _write(source / "toolkit" / "setup.py", "from setuptools import setup\n")
        self.ns["REQUIREMENTS"] = ["${PLUGIN_ROOT}/toolkit", "neqsim"]
        targets = list(self.ns["targets"]())
        self.assertEqual(
            targets[0],
            str(
                self.ns["state"]
                / "sources"
                / "1.0.0"
                / self.ns["staging_id"]()
                / "toolkit"
            ),
        )
        self.assertTrue((Path(targets[0]) / "setup.py").is_file())
        self.assertEqual(targets[1], "neqsim")

    def test_windows_staging_retries_transient_rename_access_denied(self):
        source = self.root / "source"
        _write(source / "toolkit" / "setup.py", "from setuptools import setup\n")
        self.ns["IS_WINDOWS"] = True
        self.ns["windows_long_path"] = lambda path, is_windows=None: os.fspath(path)
        original_rename = Path.rename
        staging = (
            self.ns["state"]
            / "sources"
            / "1.0.0"
            / self.ns["staging_id"]()
            / "toolkit.staging-v2"
        )
        attempts = []

        def rename(destination):
            attempts.append(destination)
            if len(attempts) < 3:
                raise PermissionError(5, "Access is denied")
            return original_rename(staging, destination)

        with mock.patch.object(Path, "rename", side_effect=rename), mock.patch.object(
            self.ns["time"], "sleep"
        ) as sleep:
            staged = self.ns["staged_source"](source / "toolkit", "toolkit")

        self.assertEqual(len(attempts), 3)
        self.assertEqual(
            staged,
            self.ns["state"]
            / "sources"
            / "1.0.0"
            / self.ns["staging_id"]()
            / "toolkit",
        )
        self.assertTrue((staged / "setup.py").is_file())
        self.assertEqual(sleep.call_args_list, [mock.call(0.2), mock.call(0.4)])

    def test_windows_staging_uses_completed_tree_when_rename_stays_denied(self):
        source = self.root / "source"
        _write(source / "toolkit" / "setup.py", "from setuptools import setup\n")
        self.ns["IS_WINDOWS"] = True
        self.ns["windows_long_path"] = lambda path, is_windows=None: os.fspath(path)
        self.ns["log"] = self.ns["state"] / "install.log"
        self.ns["root"] = source
        self.ns["REQUIREMENTS"] = ["${PLUGIN_ROOT}/toolkit"]
        self.ns["pip_install"] = mock.Mock(return_value=True)
        self.ns["install_live_requirements"] = mock.Mock(return_value=[])
        self.ns["install_internal_requirements"] = mock.Mock()
        self.ns["import_check"] = mock.Mock(return_value=(True, set()))
        self.ns["wait_for_other_installs"] = mock.Mock()
        self.ns["run_warmups"] = mock.Mock()

        with mock.patch.object(
            Path, "rename", side_effect=PermissionError(5, "Access is denied")
        ), mock.patch.object(self.ns["time"], "sleep") as sleep:
            result = self.ns["install_packages"](sys.executable)

        staged = Path(self.ns["pip_install"].call_args.args[1])
        self.assertEqual(result, 0)
        self.assertEqual(staged.name, "toolkit.staging-v2")
        self.assertTrue((staged / "setup.py").is_file())
        self.assertTrue((staged / ".neqsim-source-complete").is_file())
        self.assertTrue(staged.is_dir())
        self.assertTrue(self.ns["stamp"].is_file())
        sleep.assert_called_with(1.0)
        self.assertEqual(sleep.call_count, 4)
        self.assertIn(
            "staging rename failed after 5 attempts; using completed staging tree",
            self.ns["log"].read_text(encoding="utf-8"),
        )

    def test_windows_project_package_discovery_uses_staging_fallback(self):
        source = self.root / "source"
        _write(source / "setup.py", "from setuptools import setup\n")
        _write(source / "pyproject.toml", "[build-system]\n")
        _write(source / "README.md", "staging test\n")
        _write(
            source / "skills" / "sample" / "src" / "sample_package" / "__init__.py",
            "",
        )
        self.ns["IS_WINDOWS"] = True
        self.ns["windows_long_path"] = lambda path, is_windows=None: os.fspath(path)
        self.ns["root"] = source

        with mock.patch.object(
            Path, "rename", side_effect=PermissionError(5, "Access is denied")
        ), mock.patch.object(self.ns["time"], "sleep"):
            staged = self.ns["staged_source"](source, "project", project=True)

        self.assertEqual(staged.name, "project.staging-v2")
        self.assertTrue((staged / ".neqsim-source-complete").is_file())
        self.assertEqual(self.ns["package_source_root"](), staged)
        self.assertEqual(self.ns["skill_packages"](), ["sample_package"])

    def test_windows_project_fallback_survives_retry_after_pip_failure(self):
        source = self.root / "source"
        for name, contents in (
            ("setup.py", "from setuptools import setup\n"),
            ("pyproject.toml", "[build-system]\n"),
            ("README.md", "staging test\n"),
            ("skills/sample/SKILL.md", "test skill\n"),
            ("skills/sample/src/sample_package/__init__.py", ""),
        ):
            _write(source / name, contents)
        self.ns["IS_WINDOWS"] = True
        self.ns["windows_long_path"] = lambda path, is_windows=None: os.fspath(path)
        self.ns["root"] = source
        self.ns["EDITABLE_SELF"] = True
        self.ns["REQUIREMENTS"] = []
        legacy = (
            self.ns["state"]
            / "sources"
            / self.ns["version"]
            / self.ns["staging_id"]()
            / "project.staging"
        )
        _write(legacy / "legacy-editable-install.txt", "keep this path\n")
        self.assertEqual(self.ns["package_source_root"](), source)

        with mock.patch.object(
            Path, "rename", side_effect=PermissionError(5, "Access is denied")
        ), mock.patch.object(self.ns["time"], "sleep"):
            fallback = self.ns["staged_source"](source, "project", project=True)

        marker = fallback / ".neqsim-source-complete"
        self.assertEqual(fallback.name, "project.staging-v2")
        self.assertTrue(marker.is_file())

        rename = mock.Mock()
        with mock.patch.object(Path, "rename", rename), mock.patch.object(
            self.ns["subprocess"],
            "run",
            return_value=SimpleNamespace(returncode=1),
        ) as pip_run:
            result = self.ns["install_packages"](sys.executable)

        self.assertEqual(result, 1)
        self.assertEqual(
            Path(pip_run.call_args.args[0][5]),
            fallback,
        )
        rename.assert_not_called()
        self.assertTrue(fallback.is_dir())
        self.assertTrue(marker.is_file())
        self.assertEqual(
            (legacy / "legacy-editable-install.txt").read_text(encoding="utf-8"),
            "keep this path\n",
        )

    def test_windows_core_staging_failure_cleans_up(self):
        self.ns["IS_WINDOWS"] = True
        self.ns["REQUIREMENTS"] = ["${PLUGIN_ROOT}/toolkit", "neqsim"]
        self.ns["staged_source"] = mock.Mock(
            side_effect=PermissionError("staging denied")
        )
        self.ns["pip_install"] = mock.Mock()
        self.ns["lock"].write_text("worker", encoding="utf-8")
        self.ns["stamp"].write_text("previous install", encoding="utf-8")
        release = mock.Mock()
        self.assertEqual(self.ns["install_packages"](sys.executable, release), 1)
        release.assert_called_once()
        self.ns["pip_install"].assert_not_called()
        self.assertFalse(self.ns["lock"].exists())
        self.assertFalse(self.ns["stamp"].exists())
        output = self.ns["log"].read_text(encoding="utf-8")
        self.assertIn("failed to stage package sources: staging denied", output)
        self.assertIn("FAILED", output)

    def test_worker_cleans_locks_after_unexpected_install_failure(self):
        self.ns["_install_packages"] = mock.Mock(side_effect=OSError("disk full"))
        self.ns["lock"].write_text("worker", encoding="utf-8")
        with self.assertRaisesRegex(OSError, "disk full"):
            self.ns["run_install"](sys.executable)
        self.assertFalse(self.ns["lock"].exists())
        self.assertFalse((self.ns["state"].parent / "pip.lock").exists())

    def _main_output(self):
        with mock.patch.object(sys, "argv", ["install_skill_packages.py"]), mock.patch(
            "sys.stdout", new_callable=io.StringIO
        ) as output:
            self.assertEqual(self.ns["main"](), 0)
        return json.loads(output.getvalue())

    def test_pip_lock_serializes_and_reclaims_stale(self):
        shared = self.ns["state"].parent / "pip.lock"
        shared.write_text("1", encoding="utf-8")
        self.assertIsNone(self.ns["acquire_pip_lock"](timeout_s=0.1))
        self.assertTrue(shared.exists())
        old = shared.stat().st_mtime - self.ns["LOCK_MAX_AGE_S"] - 60
        os.utime(str(shared), (old, old))
        self.assertEqual(self.ns["acquire_pip_lock"](timeout_s=1), shared)
        shared.unlink()

    def test_import_check_waits_for_sibling_pip_stage_but_not_import_check(self):
        sibling = self.ns["state"].parent / "sibling"
        sibling.mkdir()
        (sibling / "install.lock").write_text("1234", encoding="utf-8")
        slept = []

        def fake_sleep(seconds):
            slept.append(seconds)
            (sibling / "install.lock").write_text("check", encoding="utf-8")

        with mock.patch.object(self.ns["time"], "sleep", side_effect=fake_sleep):
            self.ns["wait_for_other_installs"](timeout_s=30)
        self.assertEqual(len(slept), 1)
        with mock.patch.object(self.ns["time"], "sleep") as sleep:
            self.ns["wait_for_other_installs"](timeout_s=30)
        sleep.assert_not_called()

    def test_run_install_releases_shared_lock(self):
        self.assertEqual(self.ns["run_install"](sys.executable), 0)
        self.assertFalse((self.ns["state"].parent / "pip.lock").exists())

    def test_internal_requirements_never_prompt_and_never_fail_install(self):
        (self.root / "requirements-internal.txt").write_text(
            "# private\nprivpkg @ git+https://github.com/example/private.git\n",
            encoding="utf-8",
        )
        with mock.patch.object(
            self.ns["subprocess"], "run", return_value=SimpleNamespace(returncode=1)
        ) as run, self.ns["log"].open("w", encoding="utf-8") as out:
            skipped = self.ns["install_internal_requirements"](sys.executable, out)
        self.assertEqual(skipped, ["privpkg"])
        command = run.call_args.args[0]
        self.assertEqual(
            command[-1], "privpkg @ git+https://github.com/example/private.git"
        )
        env = run.call_args.kwargs["env"]
        self.assertEqual(env["GIT_TERMINAL_PROMPT"], "0")
        self.assertEqual(env["GCM_INTERACTIVE"], "never")
        self.assertIn("1 skipped (privpkg", self.ns["log"].read_text(encoding="utf-8"))

    def test_internal_requirements_absent_is_noop(self):
        with self.ns["log"].open("w", encoding="utf-8") as out:
            self.assertEqual(
                self.ns["install_internal_requirements"](sys.executable, out), []
            )

    def test_import_check_executes_and_reports_failure(self):
        self.ns["VERIFY_IMPORTS"] = ["json", "_neqsim_test_nonexistent_package_"]
        with self.ns["log"].open("w", encoding="utf-8") as out:
            self.assertEqual(
                self.ns["import_check"](sys.executable, out),
                (False, {"_neqsim_test_nonexistent_package_"}),
            )
        text = self.ns["log"].read_text(encoding="utf-8")
        self.assertIn("IMPORT_OK=1 IMPORT_FAILED=1", text)
        self.assertIn("FAILED _neqsim_test_nonexistent_package_", text)

    def test_import_check_verifies_mandatory_skill_distributions(self):
        _write(self.root / "skills" / "alpha" / "SKILL.md", "alpha")
        runtime_checks = {
            "schema_version": 2,
            "skills": {
                "alpha": {
                    "packages": [],
                    "requirements": ["neqsim-missing-distribution>=99"],
                    "required_skills": [],
                    "missing_skills": [],
                }
            },
        }
        _write(
            self.root / "skill-runtime-checks.json",
            json.dumps(runtime_checks),
        )
        with self.ns["log"].open("w", encoding="utf-8") as out:
            ok, failed = self.ns["import_check"](sys.executable, out)
        self.assertFalse(ok)
        self.assertEqual(
            failed, {"distribution:neqsim-missing-distribution"}
        )
        self.ns["write_skill_registry"](sys.executable, "ready", failed)
        data = json.loads(self.ns["registry"].read_text(encoding="utf-8"))
        self.assertEqual(data["skills"]["alpha"]["status"], "failed")
        self.assertIn(
            "FAILED distribution:neqsim-missing-distribution",
            self.ns["log"].read_text(encoding="utf-8"),
        )

    def test_import_check_warns_about_invalid_legacy_requirement_and_continues(self):
        _write(self.root / "skills" / "alpha" / "SKILL.md", "alpha")
        runtime_checks = {
            "schema_version": 2,
            "skills": {
                "alpha": {
                    "packages": [],
                    "requirements": [
                        "neqsim 3.29 or later (for the mineral buffer)",
                        "python>=3.0",
                        "neqsim-missing-distribution>=99",
                    ],
                    "required_skills": [],
                    "missing_skills": [],
                }
            },
        }
        _write(self.root / "skill-runtime-checks.json", json.dumps(runtime_checks))
        with self.ns["log"].open("w", encoding="utf-8") as out:
            ok, failed = self.ns["import_check"](sys.executable, out)
        self.assertFalse(ok)
        self.assertEqual(failed, {"distribution:neqsim-missing-distribution"})
        text = self.ns["log"].read_text(encoding="utf-8")
        self.assertIn("WARNING invalid requirement", text)
        self.assertIn("not checked", text)
        self.assertIn("IMPORT_OK=2 IMPORT_FAILED=1", text)

        runtime_checks["skills"]["alpha"]["requirements"].pop()
        _write(self.root / "skill-runtime-checks.json", json.dumps(runtime_checks))
        with self.ns["log"].open("w", encoding="utf-8") as out:
            self.assertEqual(self.ns["import_check"](sys.executable, out), (True, set()))
        self.assertIn(
            "IMPORT_OK=2 IMPORT_FAILED=0",
            self.ns["log"].read_text(encoding="utf-8"),
        )

    def test_import_check_skips_requirements_for_bundled_skill_distributions(self):
        skill_root = self.root / "skills" / "alpha"
        _write(skill_root / "SKILL.md", "alpha")
        _write(
            skill_root / "pyproject.toml",
            "[project]\nname = 'neqsim-bundled-skill'\n",
        )
        _write(skill_root / "src" / "json" / "__init__.py", "")
        sibling_skill = (
            self.root.parent
            / "neqsim-community"
            / "skills"
            / "engineering-data"
            / "cross-plugin-screening"
        )
        _write(
            sibling_skill.parent.parent.parent / "plugin.json",
            '{"name":"neqsim-community","version":"1.0.0"}',
        )
        _write(
            sibling_skill / "SKILL.md",
            "---\nname: cross-plugin-screening\ndescription: Synthetic fixture.\n---\n",
        )
        _write(
            sibling_skill / "pyproject.toml",
            "[project]\nname = 'neqsim-skill-cross-plugin-screening'\n",
        )
        _write(sibling_skill / "src" / "json" / "__init__.py", "")
        runtime_checks = {
            "schema_version": 2,
            "skills": {
                "alpha": {
                    "packages": ["json", "_neqsim_cross_plugin_missing_module_"],
                    "requirements": [
                        "neqsim-bundled-skill>=99",
                        "neqsim-skill-cross-plugin-screening",
                        "neqsim-bundled-skill 1.0 or later",
                        "neqsim-missing-runtime>=1.0",
                    ],
                    "required_skills": [],
                    "missing_skills": [],
                }
            },
        }
        _write(self.root / "skill-runtime-checks.json", json.dumps(runtime_checks))
        with self.ns["log"].open("w", encoding="utf-8") as out:
            self.assertEqual(
                self.ns["import_check"](sys.executable, out),
                (
                    False,
                    {
                        "_neqsim_cross_plugin_missing_module_",
                        "distribution:neqsim-missing-runtime",
                    },
                ),
            )
        self.assertIn(
            "IMPORT_FAILED=2",
            self.ns["log"].read_text(encoding="utf-8"),
        )
        self.assertIn(
            "FAILED _neqsim_cross_plugin_missing_module_",
            self.ns["log"].read_text(encoding="utf-8"),
        )
        self.assertIn(
            "WARNING invalid requirement 'neqsim-bundled-skill 1.0 or later'",
            self.ns["log"].read_text(encoding="utf-8"),
        )
        self.assertNotIn(
            "neqsim-skill-cross-plugin-screening",
            self.ns["log"].read_text(encoding="utf-8"),
        )

    def test_import_check_verifies_sibling_requirement_without_explicit_import(self):
        _write(self.root / "skills" / "alpha" / "SKILL.md", "alpha")
        sibling = self.root.parent / "community"
        _write(sibling / "plugin.json", '{"name":"community","version":"1"}')
        skill = sibling / "skills" / "category" / "example"
        _write(skill / "SKILL.md", "example")
        _write(skill / "pyproject.toml", "[project]\nname = 'sibling-example'\n")
        _write(skill / "src" / "_sibling_example_test" / "__init__.py", "")
        checks = {
            "schema_version": 2,
            "skills": {
                "alpha": {
                    "packages": [],
                    "requirements": ["sibling-example"],
                    "required_skills": [],
                    "missing_skills": [],
                }
            },
        }
        _write(self.root / "skill-runtime-checks.json", json.dumps(checks))
        site = self.root.parent / "test-site"
        site.mkdir()
        with mock.patch.dict(os.environ, {"PYTHONPATH": str(site)}):
            with self.ns["log"].open("w", encoding="utf-8") as out:
                ok, failed = self.ns["import_check"](sys.executable, out)
            self.assertFalse(ok)
            self.assertEqual(failed, {"distribution:sibling-example"})
            self.ns["write_skill_registry"](sys.executable, "ready", failed)
            registry = json.loads(self.ns["registry"].read_text(encoding="utf-8"))
            self.assertEqual(registry["skills"]["alpha"]["status"], "failed")

            _write(site / "_sibling_example_test" / "__init__.py", "")
            with self.ns["log"].open("w", encoding="utf-8") as out:
                self.assertEqual(self.ns["import_check"](sys.executable, out), (True, set()))

            _write(
                site / "_sibling_example_test" / "__init__.py",
                "raise RuntimeError('broken dependency')\n",
            )
            with self.ns["log"].open("w", encoding="utf-8") as out:
                self.assertEqual(
                    self.ns["import_check"](sys.executable, out),
                    (False, {"distribution:sibling-example"}),
                )
            self.assertIn("broken dependency", self.ns["log"].read_text(encoding="utf-8"))

            checks["skills"]["alpha"]["requirements"] = [
                'sibling-example; python_version < "0"'
            ]
            (site / "_sibling_example_test" / "__init__.py").unlink()
            _write(self.root / "skill-runtime-checks.json", json.dumps(checks))
            with self.ns["log"].open("w", encoding="utf-8") as out:
                self.assertEqual(self.ns["import_check"](sys.executable, out), (True, set()))

            checks["skills"]["alpha"]["requirements"] = ["sibling-example"]
            _write(self.root / "skill-runtime-checks.json", json.dumps(checks))
            (skill / "src" / "_sibling_example_test" / "__init__.py").unlink()
            with self.ns["log"].open("w", encoding="utf-8") as out:
                self.assertEqual(
                    self.ns["import_check"](sys.executable, out),
                    (False, {"distribution:sibling-example"}),
                )

    def test_import_check_rejects_unbundled_required_skills(self):
        _write(self.root / "skills" / "alpha" / "SKILL.md", "alpha")
        runtime_checks = {
            "schema_version": 2,
            "skills": {
                "alpha": {
                    "packages": [],
                    "requirements": [],
                    "required_skills": ["neqsim-absent"],
                    "missing_skills": ["neqsim-absent"],
                }
            },
        }
        _write(
            self.root / "skill-runtime-checks.json",
            json.dumps(runtime_checks),
        )
        with self.ns["log"].open("w", encoding="utf-8") as out:
            ok, failed = self.ns["import_check"](sys.executable, out)
        self.assertFalse(ok)
        self.assertEqual(failed, {"skill:neqsim-absent"})
        self.ns["write_skill_registry"](sys.executable, "ready", failed)
        data = json.loads(self.ns["registry"].read_text(encoding="utf-8"))
        self.assertEqual(data["skills"]["alpha"]["status"], "failed")

    def test_import_check_evaluates_python_version_requirements(self):
        _write(self.root / "skills" / "alpha" / "SKILL.md", "alpha")
        runtime_checks = {
            "schema_version": 2,
            "skills": {
                "alpha": {
                    "packages": [],
                    "requirements": ["python>=3.0"],
                    "required_skills": [],
                    "missing_skills": [],
                }
            },
        }
        _write(
            self.root / "skill-runtime-checks.json",
            json.dumps(runtime_checks),
        )
        with self.ns["log"].open("w", encoding="utf-8") as out:
            self.assertTrue(self.ns["import_check"](sys.executable, out)[0])

        runtime_checks["skills"]["alpha"]["requirements"] = ["python<0"]
        _write(
            self.root / "skill-runtime-checks.json",
            json.dumps(runtime_checks),
        )
        with self.ns["log"].open("w", encoding="utf-8") as out:
            ok, failed = self.ns["import_check"](sys.executable, out)
        self.assertFalse(ok)
        self.assertEqual(failed, {"distribution:python"})

    def test_worker_stamps_only_verified_install(self):
        self.assertEqual(self.ns["run_install"](sys.executable), 0)
        self.assertEqual(
            self.ns["stamp"].read_text(encoding="utf-8"),
            self.ns["stamp_text"](sys.executable),
        )
        self.assertIn(
            "IMPORT_OK=1 IMPORT_FAILED=0", self.ns["log"].read_text(encoding="utf-8")
        )

    def test_failed_import_removes_success_stamp_and_retries_next_session(self):
        self.ns["stamp"].write_text("old success", encoding="utf-8")
        self.ns["lock"].write_text("123", encoding="utf-8")
        self.ns["VERIFY_IMPORTS"] = ["_neqsim_test_nonexistent_package_"]
        self.assertEqual(self.ns["run_install"](sys.executable), 1)
        self.assertFalse(self.ns["stamp"].exists())
        self.assertFalse(self.ns["lock"].exists())
        self.assertIn("FAILED", self.ns["log"].read_text(encoding="utf-8"))
        self._main_output()
        self.ns["spawn_worker"].assert_called_once_with(sys.executable)

    def test_noneditable_release_is_reused_across_hosts(self):
        roots = [self.root, self.root.parent / "CLI plugin"]
        for root in roots:
            _write(root / "BUILD_MANIFEST.json", json.dumps({"content_sha256": "a" * 64}))
        self.ns["REQUIREMENTS"] = ["${PLUGIN_ROOT}/toolkit"]
        original_staging_id = self.ns["staging_id"]()
        self.ns["stamp"].write_text(self.ns["stamp_text"](sys.executable), encoding="utf-8")
        self.ns["root"] = roots[1]
        self.assertEqual(original_staging_id, self.ns["staging_id"]())
        launch_worker = mock.Mock(wraps=self.ns["launch_worker"])
        self.ns["launch_worker"] = launch_worker
        self._main_output()
        self.ns["spawn_worker"].assert_not_called()
        launch_worker.assert_called_once_with(sys.executable, "--refresh-registry")
        self.ns["lock"].unlink()
        self.ns["write_skill_registry"](sys.executable, "ready")
        self.assertNotEqual(self.ns["stamp_text"](sys.executable), self.ns["stamp_text"]("/another/python"))
        _write(roots[1] / "BUILD_MANIFEST.json", json.dumps({"content_sha256": "b" * 64}))
        self.assertNotEqual(original_staging_id, self.ns["staging_id"]())
        self._main_output()
        self.ns["spawn_worker"].assert_called_once()

    def test_stamp_tracks_editable_plugin_location(self):
        self.ns["EDITABLE_SELF"] = True
        before = self.ns["stamp_text"](sys.executable)
        self.ns["root"] = self.root.parent / "moved plugin"
        self.assertNotEqual(before, self.ns["stamp_text"](sys.executable))

    def test_ready_session_always_supplies_plugin_only_context(self):
        self.ns["write_skill_registry"](sys.executable, "ready")
        self.ns["stamp"].write_text(
            self.ns["stamp_text"](sys.executable), encoding="utf-8"
        )
        result = self._main_output()
        hook = result["hookSpecificOutput"]
        self.assertEqual(hook["hookEventName"], "SessionStart")
        context = hook["additionalContext"]
        for expected in (
            str(self.root),
            sys.executable,
            "setup=verified",
            "-m neqsim_cli",
            "-m NAME",
            "load skills by name",
            "No source checkout",
        ):
            self.assertIn(expected, context)
        self.ns["spawn_worker"].assert_not_called()

    def test_pending_session_does_not_claim_toolkit_ready(self):
        self.ns["lock"].write_text("123", encoding="utf-8")
        result = self._main_output()
        self.assertIn(
            "setup=pending or failed", result["hookSpecificOutput"]["additionalContext"]
        )
        self.ns["spawn_worker"].assert_not_called()

    def test_missing_python_context_limits_work_to_mcp(self):
        self.ns["pick_python"] = lambda: None
        result = self._main_output()
        self.assertIn(
            "Python is unavailable", result["hookSpecificOutput"]["additionalContext"]
        )
        self.ns["spawn_worker"].assert_not_called()

    def test_skills_plugins_do_not_duplicate_core_workflow_context(self):
        self.ns["plugin_name"] = "neqsim-enterprise"
        context = self.ns["runtime_context"](sys.executable, True)
        self.assertIn("neqsim-enterprise", context)
        self.assertIn("setup=verified", context)
        self.assertNotIn("-m neqsim_cli", context)

    def test_runtime_commands_quote_interpreter_paths(self):
        self.ns["os"] = SimpleNamespace(name="nt")
        windows = self.ns["runtime_context"](
            r"C:\O'Brien\Python Tools\python.exe", True
        )
        self.assertIn(r"& 'C:\O''Brien\Python Tools\python.exe' -m neqsim_cli", windows)
        self.ns["os"] = SimpleNamespace(name="posix")
        posix = self.ns["runtime_context"]("/opt/Python Tools/python", True)
        self.assertIn("'/opt/Python Tools/python' -m neqsim_cli", posix)

    def test_core_import_check_resolves_hidden_java(self):
        self.ns["VERIFY_IMPORTS"] = ["neqsim"]
        with mock.patch.object(
            self.ns["subprocess"],
            "run",
            return_value=SimpleNamespace(
                returncode=0, stdout="IMPORT_OK=1 IMPORT_FAILED=0\n"
            ),
        ) as run:
            self.assertEqual(
                self.ns["import_check"](sys.executable, io.StringIO()), (True, set())
            )
        code = run.call_args.args[0][2]
        self.assertLess(
            code.index("ensure_java_home()"), code.index("importlib.import_module")
        )

    def test_worker_lock_cleanup_during_readiness_check(self):
        worker = mock.Mock()
        worker.stat.side_effect = FileNotFoundError("worker finished")
        self.assertFalse(self.ns["worker_is_active"](worker))
        worker.stat.assert_called_once_with()
        worker.exists.assert_not_called()

        worker.stat.side_effect = None
        with mock.patch.object(self.ns["time"], "time", return_value=10000):
            worker.stat.return_value = SimpleNamespace(st_mtime=9999)
            self.assertTrue(self.ns["worker_is_active"](worker))
            worker.stat.return_value = SimpleNamespace(
                st_mtime=10000 - self.ns["LOCK_MAX_AGE_S"]
            )
            self.assertFalse(self.ns["worker_is_active"](worker))

    def test_success_stamp_removed_during_readiness_check(self):
        stamp = mock.Mock()
        stamp.read_text.side_effect = FileNotFoundError("worker invalidated stamp")
        with mock.patch.dict(self.ns, {"stamp": stamp}):
            self.assertFalse(self.ns["stamp_matches"](sys.executable))
            stamp.read_text.assert_called_once_with(encoding="utf-8")
            stamp.exists.assert_not_called()
            stamp.read_text.side_effect = None
            stamp.read_text.return_value = self.ns["stamp_text"](sys.executable)
            self.assertTrue(self.ns["stamp_matches"](sys.executable))
            stamp.read_text.return_value = "stale"
            self.assertFalse(self.ns["stamp_matches"](sys.executable))

    def test_worker_cleanup_does_not_remove_a_successor_lock(self):
        original = self.ns["install_packages"]

        def install_then_new_worker(python, release, token):
            result = original(python, release, token)
            self.ns["lock"].write_text("successor", encoding="utf-8")
            return result

        self.ns["lock"].write_text("first worker", encoding="utf-8")
        self.ns["install_packages"] = install_then_new_worker
        self.assertEqual(self.ns["run_install"](sys.executable), 0)
        self.assertEqual(self.ns["lock"].read_text(encoding="utf-8"), "successor")

    def test_detached_worker_without_python_releases_lock(self):
        self.ns["pick_python"] = lambda: None
        for mode in ("--run", "--refresh-registry"):
            with self.subTest(mode=mode):
                token = self.ns["claim_worker_lock"]("check")
                with mock.patch.object(
                    sys,
                    "argv",
                    ["install_skill_packages.py", mode, "--lock-token", token],
                ):
                    self.assertEqual(self.ns["main"](), 1)
                self.assertFalse(self.ns["lock"].exists())

    def test_detached_worker_with_stale_token_cannot_release_current_lock(self):
        token = self.ns["claim_worker_lock"]("install")
        with mock.patch.object(
            sys,
            "argv",
            ["install_skill_packages.py", "--run", "--lock-token", "stale-token"],
        ):
            self.assertEqual(self.ns["main"](), 1)
        self.assertTrue(self.ns["owns_worker_lock"](token))
        self.ns["release_worker_lock"](token)

    def test_worker_launch_failure_does_not_block_retry(self):
        for mode in ("--run", "--refresh-registry"):
            with self.subTest(mode=mode):
                if mode == "--refresh-registry":
                    self.ns["stamp"].write_text(
                        self.ns["stamp_text"](sys.executable), encoding="utf-8"
                    )
                self.ns["detached"].side_effect = OSError("launch failed")
                with self.assertRaisesRegex(OSError, "launch failed"):
                    self.ns["launch_worker"](sys.executable, mode)
                self.assertFalse(self.ns["lock"].exists())
                self.ns["detached"].side_effect = None
                self.ns["launch_worker"](sys.executable, mode)
                self.assertTrue(self.ns["lock"].exists())
                args = self.ns["detached"].call_args.args[0]
                self.assertEqual(
                    args[:3],
                    [sys.executable, str(Path(self.ns["__file__"]).resolve()), mode],
                )
                self.assertEqual(args[3], "--lock-token")
                self.assertEqual(args[4], self.ns["current_worker_token"]())
                self.ns["lock"].unlink()

    def test_registry_refresh_launch_failure_allows_next_session(self):
        self.ns["stamp"].write_text(
            self.ns["stamp_text"](sys.executable), encoding="utf-8"
        )
        self.ns["detached"].side_effect = OSError("launch failed")
        with self.assertRaisesRegex(OSError, "launch failed"):
            self._main_output()
        self.assertFalse(self.ns["lock"].exists())
        self.ns["detached"].side_effect = None
        result = self._main_output()
        self.assertIn(
            "setup=pending or failed", result["hookSpecificOutput"]["additionalContext"]
        )
        args = self.ns["detached"].call_args.args[0]
        self.assertEqual(args[2], "--refresh-registry")
        self.assertEqual(args[3], "--lock-token")

    def test_pip_lock_acquisition_failure_releases_worker_lock(self):
        self.ns["lock"].write_text("1234", encoding="utf-8")
        with mock.patch.dict(
            self.ns,
            {
                "acquire_pip_lock": mock.Mock(
                    side_effect=OSError("pip lock unavailable")
                )
            },
        ):
            with self.assertRaisesRegex(OSError, "pip lock unavailable"):
                self.ns["run_install"](sys.executable)
        self.assertFalse(self.ns["lock"].exists())
        self.assertFalse(self.ns["stamp"].exists())
        self.assertEqual(self.ns["run_install"](sys.executable), 0)
        self.assertTrue(self.ns["stamp"].exists())

    def test_registry_publication_failure_releases_worker_lock(self):
        self.ns["lock"].write_text("1234", encoding="utf-8")
        with mock.patch.dict(
            self.ns,
            {
                "write_skill_registry": mock.Mock(
                    side_effect=OSError("registry unavailable")
                )
            },
        ):
            with self.assertRaisesRegex(OSError, "registry unavailable"):
                self.ns["run_install"](sys.executable)
        self.assertFalse(self.ns["lock"].exists())
        self.assertFalse((self.ns["state"].parent / "pip.lock").exists())
        self.assertFalse(self.ns["stamp"].exists())
        self.assertEqual(self.ns["run_install"](sys.executable), 0)
        self.assertTrue(self.ns["stamp"].exists())

    def test_registry_maps_flat_and_nested_skills_and_failed_imports(self):
        _write(self.root / "skills" / "alpha" / "SKILL.md", "alpha")
        _write(self.root / "skills" / "alpha" / "src" / "alpha" / "__init__.py", "")
        _write(self.root / "skills" / "category" / "beta" / "SKILL.md", "beta")
        _write(
            self.root / "skills" / "category" / "beta" / "src" / "beta" / "__init__.py",
            "",
        )
        _write(self.root / "skills" / "guide" / "SKILL.md", "guide")
        self.ns["write_skill_registry"](sys.executable, "ready", {"beta"})
        data = json.loads(self.ns["registry"].read_text(encoding="utf-8"))
        self.assertEqual(data["plugin_root"], str(self.root))
        self.assertEqual(data["skills"]["alpha"]["status"], "ready")
        self.assertEqual(data["skills"]["alpha"]["interpreter"], REGISTRY_PYTHON)
        self.assertEqual(data["skills"]["beta"]["status"], "failed")
        self.assertEqual(data["skills"]["beta"]["packages"], ["beta"])
        self.assertEqual(data["skills"]["beta"]["requirements"], [])
        self.assertEqual(data["skills"]["guide"]["status"], "ready")
        self.ns["write_skill_registry"](None, "failed")
        failed = json.loads(self.ns["registry"].read_text(encoding="utf-8"))
        self.assertIsNone(failed["skills"]["alpha"]["interpreter"])
        self.assertEqual(failed["skills"]["alpha"]["status"], "failed")

    def test_skill_lookup_requires_unique_ready_existing_runtime(self):
        _write(self.root / "skills" / "alpha" / "SKILL.md", "alpha")
        self.ns["write_skill_registry"](sys.executable, "ready")
        lookup = self.ns["lookup_skill_python"]
        with mock.patch("sys.stdout", new_callable=io.StringIO) as output:
            self.assertEqual(lookup("neqsim:alpha"), 0)
        self.assertEqual(output.getvalue().strip(), REGISTRY_PYTHON)
        sibling = self.ns["state"].parent / "sibling" / "skill-registry.json"
        data = json.loads(self.ns["registry"].read_text(encoding="utf-8"))
        data["plugin"] = "sibling"
        _write(sibling, json.dumps(data))
        with mock.patch("sys.stderr", new_callable=io.StringIO) as errors:
            self.assertEqual(lookup("alpha"), 1)
            self.assertIn("ambiguous", errors.getvalue())
        with mock.patch("sys.stdout", new_callable=io.StringIO):
            self.assertEqual(lookup("neqsim:alpha"), 0)
        for interpreter, status in (
            (sys.executable, "pending"),
            (str(self.root / "missing-python"), "ready"),
        ):
            with self.subTest(interpreter=interpreter, status=status):
                self.ns["write_skill_registry"](interpreter, status)
                with mock.patch("sys.stderr", new_callable=io.StringIO) as errors:
                    self.assertEqual(lookup("neqsim:alpha"), 1)
                self.assertIn("install.log", errors.getvalue())

    def test_qualified_lookup_ignores_malformed_sibling_registry(self):
        _write(self.root / "skills" / "guide" / "SKILL.md", "guide")
        self.ns["write_skill_registry"](sys.executable, "ready")
        sibling = self.ns["state"].parent / "broken" / "skill-registry.json"
        _write(sibling, "{broken")
        with mock.patch("sys.stdout", new_callable=io.StringIO) as output:
            self.assertEqual(self.ns["lookup_skill_python"]("neqsim:guide"), 0)
        self.assertEqual(output.getvalue().strip(), REGISTRY_PYTHON)
        with mock.patch("sys.stderr", new_callable=io.StringIO) as errors:
            self.assertEqual(self.ns["lookup_skill_python"]("broken:guide"), 1)
        self.assertIn("Cannot read skill registry", errors.getvalue())

    def test_lookup_and_readiness_reject_malformed_registry_shapes(self):
        _write(self.root / "skills" / "guide" / "SKILL.md", "guide")
        self.ns["write_skill_registry"](sys.executable, "ready")
        registry = self.ns["registry"]
        original = json.loads(registry.read_text(encoding="utf-8"))
        for skills in (
            ["guide"],
            None,
            {"guide": []},
            {"guide": "invalid"},
            {"guide": None},
        ):
            with self.subTest(skills=skills):
                _write(registry, json.dumps(dict(original, skills=skills)))
                with mock.patch("sys.stderr", new_callable=io.StringIO) as errors:
                    self.assertEqual(self.ns["lookup_skill_python"]("neqsim:guide"), 1)
                self.assertIn("Cannot read skill registry", errors.getvalue())
                self.assertFalse(self.ns["registry_matches"](sys.executable))

    def test_unqualified_lookup_rejects_malformed_plugin_identity(self):
        _write(self.root / "skills" / "guide" / "SKILL.md", "guide")
        self.ns["write_skill_registry"](sys.executable, "ready")
        registry = self.ns["registry"]
        original = json.loads(registry.read_text(encoding="utf-8"))
        for owner in (None, [], "", "different-plugin"):
            with self.subTest(owner=owner):
                _write(registry, json.dumps(dict(original, plugin=owner)))
                self.assertFalse(self.ns["registry_matches"](sys.executable))
                for query in ("guide", "neqsim:guide"):
                    with mock.patch("sys.stderr", new_callable=io.StringIO) as errors:
                        self.assertEqual(self.ns["lookup_skill_python"](query), 1)
                    self.assertIn("Cannot read skill registry", errors.getvalue())
        _write(registry, json.dumps(original))
        self.assertTrue(self.ns["registry_matches"](sys.executable))

    def test_registry_readiness_requires_current_skill_package_inventory(self):
        _write(self.root / "skills" / "guide" / "SKILL.md", "guide")
        self.ns["write_skill_registry"](sys.executable, "ready")
        matches = self.ns["registry_matches"]
        self.assertTrue(matches(sys.executable))
        _write(self.root / "skills" / "guide" / "src" / "added" / "__init__.py", "")
        self.assertFalse(matches(sys.executable))
        self.ns["write_skill_registry"](sys.executable, "ready")
        self.assertTrue(matches(sys.executable))
        registry = self.ns["registry"]
        data = json.loads(registry.read_text(encoding="utf-8"))
        del data["skills"]["guide"]["packages"]
        _write(registry, json.dumps(data))
        self.assertFalse(matches(sys.executable))
        self.ns["write_skill_registry"](sys.executable, "ready")
        data = json.loads(registry.read_text(encoding="utf-8"))
        del data["skills"]["guide"]["required_skills"]
        _write(registry, json.dumps(data))
        self.assertFalse(matches(sys.executable))

    def test_skill_lookup_checks_selected_plugin_package_inventory(self):
        _write(self.root / "skills" / "guide" / "SKILL.md", "guide")
        self.ns["write_skill_registry"](sys.executable, "ready")
        sibling_root = self.root / "sibling"
        _write(sibling_root / "plugin.json", '{"name":"sibling","version":"1.0.0"}')
        _write(sibling_root / "skills" / "category" / "guide" / "SKILL.md", "guide")
        registry = self.ns["state"].parent / "sibling" / "skill-registry.json"
        data = json.loads(self.ns["registry"].read_text(encoding="utf-8"))
        data.update(plugin="sibling", plugin_root=str(sibling_root), version="1.0.0")
        _write(registry, json.dumps(data))
        lookup = self.ns["lookup_skill_python"]
        with mock.patch("sys.stdout", new_callable=io.StringIO):
            self.assertEqual(lookup("sibling:guide"), 0)
        _write(
            sibling_root
            / "skills"
            / "category"
            / "guide"
            / "src"
            / "added"
            / "__init__.py",
            "",
        )
        with mock.patch("sys.stderr", new_callable=io.StringIO) as errors:
            self.assertEqual(lookup("sibling:guide"), 1)
        self.assertIn("busy or stale", errors.getvalue())
        with mock.patch("sys.stdout", new_callable=io.StringIO):
            self.assertEqual(lookup("neqsim:guide"), 0)
        data["skills"]["guide"]["packages"] = ["added"]
        _write(registry, json.dumps(data))
        with mock.patch("sys.stdout", new_callable=io.StringIO):
            self.assertEqual(lookup("sibling:guide"), 0)
        (sibling_root / "skills" / "category" / "guide" / "SKILL.md").unlink()
        with mock.patch("sys.stderr", new_callable=io.StringIO):
            self.assertEqual(lookup("sibling:guide"), 1)

    def test_existing_install_refreshes_registry_without_pip(self):
        _write(self.root / "skills" / "guide" / "SKILL.md", "guide")
        self.ns["stamp"].write_text(
            self.ns["stamp_text"](sys.executable), encoding="utf-8"
        )
        self.ns["run_warmups"] = mock.Mock()
        result = self._main_output()
        self.assertIn(
            "setup=pending or failed", result["hookSpecificOutput"]["additionalContext"]
        )
        self.ns["run_warmups"].assert_not_called()
        data = json.loads(self.ns["registry"].read_text(encoding="utf-8"))
        self.assertEqual(data["skills"]["guide"]["status"], "pending")
        args = self.ns["detached"].call_args.args[0]
        self.assertEqual(args[:3], [
            sys.executable,
            str(Path(self.ns["__file__"]).resolve()),
            "--refresh-registry",
        ])
        self.assertEqual(args[3], "--lock-token")
        result = self._main_output()
        self.assertIn(
            "setup=pending or failed", result["hookSpecificOutput"]["additionalContext"]
        )
        self.ns["run_warmups"].assert_not_called()
        self.ns["detached"].assert_called_once()
        with mock.patch.object(
            self.ns["subprocess"], "run", wraps=subprocess.run
        ) as run:
            token = self.ns["current_worker_token"]()
            self.assertEqual(self.ns["refresh_registry"](sys.executable, token), 0)
        self.assertEqual(run.call_args.args[0][1], "-c")
        data = json.loads(self.ns["registry"].read_text(encoding="utf-8"))
        self.assertEqual(data["skills"]["guide"]["status"], "ready")
        self.assertFalse(self.ns["lock"].exists())
        result = self._main_output()
        self.assertIn(
            "setup=verified", result["hookSpecificOutput"]["additionalContext"]
        )
        self.ns["run_warmups"].assert_called_once_with(sys.executable)
        self.ns["detached"].assert_called_once()

    def test_skill_lookup_rejects_busy_and_outdated_registry(self):
        _write(self.root / "skills" / "guide" / "SKILL.md", "guide")
        self.ns["write_skill_registry"](sys.executable, "ready")
        self.ns["lock"].write_text("worker", encoding="utf-8")
        with mock.patch("sys.stderr", new_callable=io.StringIO) as errors:
            self.assertEqual(self.ns["lookup_skill_python"]("neqsim:guide"), 1)
            self.assertIn("busy or stale", errors.getvalue())
        self.ns["lock"].unlink()
        _write(self.root / "plugin.json", '{"name":"neqsim","version":"2.0.0"}')
        with mock.patch("sys.stderr", new_callable=io.StringIO) as errors:
            self.assertEqual(self.ns["lookup_skill_python"]("neqsim:guide"), 1)
            self.assertIn("busy or stale", errors.getvalue())

    def test_skill_lookup_rejects_active_shared_pip_lock(self):
        _write(self.root / "skills" / "guide" / "SKILL.md", "guide")
        self.ns["write_skill_registry"](sys.executable, "ready")
        pip_lock = self.ns["state"].parent / "pip.lock"
        pip_lock.write_text("installer", encoding="utf-8")
        with mock.patch("sys.stderr", new_callable=io.StringIO) as errors:
            self.assertEqual(self.ns["lookup_skill_python"]("neqsim:guide"), 1)
        self.assertIn("busy or stale", errors.getvalue())

        pip_lock.unlink()
        with mock.patch("sys.stdout", new_callable=io.StringIO) as output:
            self.assertEqual(self.ns["lookup_skill_python"]("neqsim:guide"), 0)
        self.assertEqual(output.getvalue().strip(), REGISTRY_PYTHON)

    def test_stamp_distinguishes_venv_symlink_from_base_python(self):
        executable = self.root / "venv-python"
        try:
            executable.symlink_to(sys.executable)
        except OSError:
            self.skipTest("symlinks are unavailable")
        self.assertEqual(
            self.ns["stamp_text"](str(executable)).splitlines()[1],
            os.path.normcase(executable),
        )

    def test_failed_registry_refresh_invalidates_stamp_and_reports_failure(self):
        _write(self.root / "skills" / "guide" / "SKILL.md", "guide")
        self.ns["VERIFY_IMPORTS"] = ["_neqsim_test_nonexistent_package_"]
        self.ns["stamp"].write_text("old success", encoding="utf-8")
        self.ns["stamp"].write_text(
            self.ns["stamp_text"](sys.executable), encoding="utf-8"
        )
        token = self.ns["claim_worker_lock"]("check")
        self.assertEqual(self.ns["refresh_registry"](sys.executable, token), 1)
        data = json.loads(self.ns["registry"].read_text(encoding="utf-8"))
        self.assertEqual(data["skills"]["guide"]["status"], "failed")
        self.assertFalse(self.ns["stamp"].exists())
        self.assertFalse(self.ns["lock"].exists())

    def test_registry_refresh_requires_a_valid_install_stamp(self):
        token = self.ns["claim_worker_lock"]("check")
        self.ns["import_check"] = mock.Mock(
            side_effect=AssertionError("must not check an unverified install")
        )
        self.assertEqual(self.ns["refresh_registry"](sys.executable, token), 1)
        self.ns["import_check"].assert_not_called()
        self.assertFalse(self.ns["lock"].exists())

    def test_skill_lookup_cli_does_not_trigger_install_or_python_discovery(self):
        _write(self.root / "skills" / "guide" / "SKILL.md", "guide")
        self.ns["write_skill_registry"](sys.executable, "ready")
        self.ns["pick_python"] = mock.Mock(side_effect=AssertionError("not needed"))
        with mock.patch.object(
            sys, "argv", ["install_skill_packages.py", "--skill-python", "neqsim:guide"]
        ), mock.patch("sys.stdout", new_callable=io.StringIO) as output:
            self.assertEqual(self.ns["main"](), 0)
        self.assertEqual(output.getvalue().strip(), REGISTRY_PYTHON)
        self.ns["spawn_worker"].assert_not_called()
        with mock.patch.object(
            sys, "argv", ["install_skill_packages.py", "--skill-python"]
        ), mock.patch("sys.stderr", new_callable=io.StringIO) as errors:
            self.assertEqual(self.ns["main"](), 2)
        self.assertIn("Usage:", errors.getvalue())


class LocalizeCommandsTest(unittest.TestCase):
    modules = {"skill_search", "generate_sources_md", "pdf_ocr"}

    def test_uv_and_python_commands_become_module_calls(self):
        text = (
            "uv run --project devtools --locked devtools/generate_sources_md.py <task> --organize\n"
            'uv run --project devtools devtools/skill_search.py "x"\n'
            "python devtools/pdf_ocr.py a.pdf --pid\n"
            "python3 devtools/skill_search.py y\n"
        )
        out = bap.localize_commands(text, self.modules)
        self.assertIn("<python> -m generate_sources_md <task> --organize", out)
        self.assertIn('<python> -m skill_search "x"', out)
        self.assertIn("<python> -m pdf_ocr a.pdf --pid", out)
        self.assertIn("<python> -m skill_search y", out)
        self.assertNotIn("uv run", out)

    def test_scripts_outside_the_toolkit_are_left_alone(self):
        text = "uv run --project devtools --locked devtools/build_agent_plugin.py --check\n"
        self.assertEqual(bap.localize_commands(text, self.modules), text)

    def test_every_rewritten_module_is_installed_and_runnable(self):
        modules = bap.toolkit_modules()
        for name in ("unisim_reader", "pdf_ocr", "skill_search", "generate_sources_md"):
            self.assertIn(name, modules)
            source = (Path(bap.DEVTOOLS) / (name + ".py")).read_text(encoding="utf-8")
            self.assertIn("__main__", source, name + " must run as python -m " + name)

    def test_markdown_tree_only_changes_markdown(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write(
                root / "a.md", "uv run --project devtools devtools/skill_search.py q\n"
            )
            _write(
                root / "a.py", "uv run --project devtools devtools/skill_search.py q\n"
            )
            self.assertEqual(bap.localize_markdown_tree(root, self.modules), 1)
            self.assertIn(
                "<python> -m skill_search q",
                (root / "a.md").read_text(encoding="utf-8"),
            )
            self.assertIn("uv run", (root / "a.py").read_text(encoding="utf-8"))


class RewriteRepoLinksTest(unittest.TestCase):
    def test_repo_links_become_github_urls_and_local_links_stay(self):
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp) / "repo"
            skill = repo / ".github" / "skills" / "demo"
            _write(repo / "docs" / "guide.md", "guide")
            _write(repo / "src" / "Thing.java", "class Thing {}")
            _write(skill / "reference.md", "ref")
            _write(
                skill / "SKILL.md",
                "[a](../../../docs/guide.md#sec) [b](../../../src/Thing.java) "
                "[c](docs/guide.md) [d](reference.md) [e](figures/x.png) "
                "[f](https://example.com/x.md) [g](../../../docs/missing.md)\n",
            )
            dest = Path(tmp) / "out" / "demo"
            import shutil

            shutil.copytree(str(skill), str(dest))
            count = bap.rewrite_repo_links(skill, dest, repo_root=repo)
            text = (dest / "SKILL.md").read_text(encoding="utf-8")
            self.assertEqual(count, 3)
            self.assertIn("(" + bap.REPO_BLOB_URL + "docs/guide.md#sec)", text)
            self.assertIn("(" + bap.REPO_BLOB_URL + "src/Thing.java)", text)
            self.assertIn("(" + bap.REPO_BLOB_URL + "docs/guide.md)", text)
            self.assertIn("(reference.md)", text)
            self.assertIn("(figures/x.png)", text)
            self.assertIn("(../../../docs/missing.md)", text)

    def test_skill_outside_repo_is_not_rewritten(self):
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp) / "repo"
            _write(repo / "docs" / "guide.md", "guide")
            other = Path(tmp) / "community" / "skills" / "demo"
            _write(other / "SKILL.md", "[c](docs/guide.md)\n")
            dest = Path(tmp) / "out" / "demo"
            import shutil

            shutil.copytree(str(other), str(dest))
            self.assertEqual(bap.rewrite_repo_links(other, dest, repo_root=repo), 0)


class ToolkitPackagingTest(unittest.TestCase):
    def test_shipped_modules_only_import_shipped_local_modules(self):
        import ast

        devtools = Path(bap.DEVTOOLS)
        text = (devtools / "pyproject.toml").read_text(encoding="utf-8")
        modules = set(bap._toml_string_list(text, "py-modules"))
        packages = set(bap._toml_string_list(text, "packages"))
        local_modules = {p.stem for p in devtools.glob("*.py")}
        local_packages = {
            p.name
            for p in devtools.iterdir()
            if p.is_dir() and (p / "__init__.py").exists()
        }
        files = [devtools / (m + ".py") for m in modules]
        for package in packages:
            files += devtools.joinpath(*package.split(".")).rglob("*.py")
        missing = {}
        for path in files:
            if "tests" in path.parts or path.name.startswith("test_"):
                continue
            for node in ast.walk(ast.parse(path.read_text(encoding="utf-8"))):
                if isinstance(node, ast.Import):
                    names = [a.name.split(".")[0] for a in node.names]
                elif (
                    isinstance(node, ast.ImportFrom) and node.level == 0 and node.module
                ):
                    names = [node.module.split(".")[0]]
                else:
                    continue
                for name in names:
                    if (name in local_modules and name not in modules) or (
                        name in local_packages
                        and not any(
                            p == name or p.startswith(name + ".") for p in packages
                        )
                    ):
                        missing.setdefault(name, set()).add(path.name)
        self.assertEqual(
            missing, {}, "modules imported by the toolkit but not packaged"
        )

    def test_every_subpackage_of_a_declared_package_is_declared(self):
        devtools = Path(bap.DEVTOOLS)
        text = (devtools / "pyproject.toml").read_text(encoding="utf-8")
        declared = set(bap._toml_string_list(text, "packages"))
        missing = []
        for package in sorted(declared):
            base = devtools / package.replace(".", os.sep)
            for init in base.rglob("__init__.py"):
                name = ".".join(init.parent.relative_to(devtools).parts)
                if (
                    name not in declared
                    and not name.endswith(".tests")
                    and "__pycache__" not in name
                ):
                    missing.append(name)
        self.assertEqual(
            missing, [], "subpackages missing from [tool.setuptools] packages"
        )


class BumpTest(unittest.TestCase):
    def test_bump(self):
        self.assertEqual(bap.bump("1.2.3", "patch"), "1.2.4")
        self.assertEqual(bap.bump("1.2.3", "minor"), "1.3.0")
        self.assertEqual(bap.bump("1.2.3", "major"), "2.0.0")


if __name__ == "__main__":
    unittest.main()
