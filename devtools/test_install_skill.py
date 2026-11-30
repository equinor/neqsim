"""Tests for NeqSim community skill catalog loading and online discovery."""

import os
import sys
import unittest
from unittest import mock

sys.path.insert(0, os.path.dirname(__file__))

import install_skill


class InstallSkillDiscoveryTest(unittest.TestCase):
    """Regression tests for repository-based skill discovery."""

    def test_fetch_github_bytes_falls_back_to_gh_cli_auth(self):
        """Private repo file fetches should work with an active gh login."""
        http_error = install_skill.urllib.error.HTTPError(
            "https://raw.githubusercontent.com/owner/private/main/SKILL.md",
            404,
            "Not Found",
            None,
            None,
        )

        with mock.patch.object(
            install_skill, "_github_request", side_effect=http_error
        ), mock.patch.object(
            install_skill.subprocess, "check_output", return_value=b"skill"
        ) as mocked_gh:
            content, branch, source = install_skill._fetch_github_bytes(
                "owner/private", "skills/demo/SKILL.md", branch="main"
            )

        self.assertEqual(b"skill", content)
        self.assertEqual("main", branch)
        self.assertIn("gh api", source)
        self.assertTrue(mocked_gh.called)

    def test_fetch_github_bytes_prefers_gh_cli_when_requested(self):
        """Catalog entries can request browser/SSO-backed gh before raw HTTP."""
        with mock.patch.object(
            install_skill, "_github_request"
        ) as mocked_http, mock.patch.object(
            install_skill.subprocess, "check_output", return_value=b"skill"
        ) as mocked_gh:
            content, branch, source = install_skill._fetch_github_bytes(
                "owner/private",
                "skills/demo/SKILL.md",
                branch="main",
                auth="github-cli",
            )

        self.assertEqual(b"skill", content)
        self.assertEqual("main", branch)
        self.assertIn("gh api", source)
        mocked_http.assert_not_called()
        self.assertTrue(mocked_gh.called)

    def test_list_github_tree_paths_falls_back_to_gh_cli_auth(self):
        """Private repo tree scans should work with an active gh login."""
        http_error = install_skill.urllib.error.HTTPError(
            "https://api.github.com/repos/owner/private/git/trees/main?recursive=1",
            404,
            "Not Found",
            None,
            None,
        )
        gh_response = b'{"tree":[{"type":"blob","path":"skills/demo/SKILL.md"}]}'

        with mock.patch.object(
            install_skill, "_github_request", side_effect=http_error
        ), mock.patch.object(
            install_skill.subprocess, "check_output", return_value=gh_response
        ):
            branch, paths = install_skill._list_github_tree_paths(
                "owner/private", branch="main"
            )

        self.assertEqual("main", branch)
        self.assertEqual(["skills/demo/SKILL.md"], paths)

    def test_remote_catalog_discovery_normalizes_skills(self):
        """Remote repository catalogs should become installable skill entries."""
        remote_catalog = """
catalog_version: "1.0"
skills:
  - name: neqsim-fluid-quality-check
    version: "0.1.0"
    description: "Fluid checks. USE WHEN: validating compositions."
    author: "neqsim-community"
    repo: "equinor/neqsim-community-skills"
    path: "skills/pvt/neqsim-fluid-quality-check/SKILL.md"
    tags: [pvt, validation]
"""
        repository = {
            "repo": "equinor/neqsim-community-skills",
            "catalog_path": "community-skills.yaml",
            "tags": ["community"],
            "min_neqsim_version": "3.7.0",
        }

        with mock.patch.object(
            install_skill, "_get_default_github_branch", return_value="main"
        ), mock.patch.object(
            install_skill, "_local_repository_root", return_value=None
        ), mock.patch.object(
            install_skill, "_fetch_github_text", return_value=remote_catalog
        ):
            skills = install_skill._discover_github_repository_skills(repository)

        self.assertEqual(1, len(skills))
        self.assertEqual("neqsim-fluid-quality-check", skills[0]["name"])
        self.assertEqual("equinor/neqsim-community-skills", skills[0]["repo"])
        self.assertEqual(
            "skills/pvt/neqsim-fluid-quality-check/SKILL.md", skills[0]["path"]
        )
        self.assertEqual("main", skills[0]["branch"])
        self.assertIn("pvt", skills[0]["tags"])
        self.assertIn("community", skills[0]["tags"])
        self.assertEqual("3.7.0", skills[0]["min_neqsim_version"])

    def test_repository_discovery_falls_back_to_scanning_skill_files(self):
        """If no remote catalog is present, SKILL.md frontmatter is enough."""
        skill_md = """---
name: neqsim-scanned-skill
version: "0.2.0"
description: "Scanned skill. USE WHEN: testing repository scanning."
last_verified: "2026-05-31"
---

# Scanned Skill

Use this process skill for tests.
"""

        def fake_fetch_text(_repo, path, branch=None, auth=None):
            if path == "community-skills.yaml":
                raise RuntimeError("remote catalog missing")
            return skill_md

        repository = {
            "repo": "owner/repo",
            "skill_path_glob": "skills/**/SKILL.md",
            "tags": ["community"],
        }

        with mock.patch.object(
            install_skill, "_get_default_github_branch", return_value="main"
        ), mock.patch.object(
            install_skill, "_local_repository_root", return_value=None
        ), mock.patch.object(
            install_skill,
            "_list_github_tree_paths",
            return_value=("main", ["skills/demo/SKILL.md", "README.md"]),
        ), mock.patch.object(
            install_skill, "_fetch_github_text", side_effect=fake_fetch_text
        ):
            skills = install_skill._discover_github_repository_skills(repository)

        self.assertEqual(1, len(skills))
        self.assertEqual("neqsim-scanned-skill", skills[0]["name"])
        self.assertEqual("0.2.0", skills[0]["version"])
        self.assertEqual("skills/demo/SKILL.md", skills[0]["path"])
        self.assertEqual("owner/repo", skills[0]["repo"])
        self.assertIn("process", skills[0]["tags"])
        self.assertIn("community", skills[0]["tags"])

    def test_repository_discovery_can_prefix_private_skill_names(self):
        """Private repository scans may prefix discovered install ids."""
        skill_md = """---
name: hydrate-screening
description: "Hydrate screening skill."
---

# Hydrate Screening
"""

        def fake_fetch_text(_repo, path, branch=None, auth=None):
            if path == "community-skills.yaml":
                raise RuntimeError("remote catalog missing")
            return skill_md

        repository = {
            "repo": "owner/private",
            "skill_path_glob": "skills/**/SKILL.md",
            "name_prefix": "enterprise-",
        }

        with mock.patch.object(
            install_skill, "_get_default_github_branch", return_value="main"
        ), mock.patch.object(
            install_skill, "_local_repository_root", return_value=None
        ), mock.patch.object(
            install_skill,
            "_list_github_tree_paths",
            return_value=("main", ["skills/demo/SKILL.md"]),
        ), mock.patch.object(
            install_skill, "_fetch_github_text", side_effect=fake_fetch_text
        ):
            skills = install_skill._discover_github_repository_skills(repository)

        self.assertEqual("enterprise-hydrate-screening", skills[0]["name"])

    def test_git_repository_discovery_reads_catalog_without_tokens(self):
        """Git sources use git credentials and do not need GitHub tokens."""
        import shutil
        import tempfile
        from pathlib import Path

        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            fixture_repo = tmp_path / "fixture"
            fixture_repo.mkdir()
            (fixture_repo / "enterprise-skills.yaml").write_text(
                "skills:\n"
                "  - name: hydrate-screening\n"
                "    description: Private hydrate screening.\n"
                "    source: git\n"
                "    path: skills/hydrate/SKILL.md\n",
                encoding="utf-8",
            )

            def fake_clone(_entry, destination):
                shutil.copytree(str(fixture_repo), str(destination))
                return "main"

            repository = {
                "source": "git",
                "auth": "git-credential-manager",
                "url": "https://git.internal/skills.git",
                "catalog_path": "enterprise-skills.yaml",
                "name_prefix": "enterprise-",
            }
            with mock.patch.object(
                install_skill, "_clone_git_repository", side_effect=fake_clone
            ):
                skills = install_skill._discover_git_repository_skills(repository)

        self.assertEqual(1, len(skills))
        self.assertEqual("enterprise-hydrate-screening", skills[0]["name"])
        self.assertEqual("git", skills[0]["source"])
        self.assertEqual("git-credential-manager", skills[0]["auth"])
        self.assertEqual("https://git.internal/skills.git", skills[0]["url"])

    def test_github_repository_discovery_prefers_local_sibling_catalog(self):
        """GitHub catalog entries should use a checked-out sibling repo when present."""
        import tempfile
        from pathlib import Path

        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            neqsim_root = tmp_path / "neqsim"
            sibling = tmp_path / "neqsim-enterprise-skills"
            neqsim_root.mkdir()
            sibling.mkdir()
            (sibling / "README.md").write_text("Enterprise skills.\n", encoding="utf-8")
            skill_file = (
                sibling
                / "skills"
                / "engineering-data"
                / "enterprise-stid-live-lookup"
                / "SKILL.md"
            )
            skill_file.parent.mkdir(parents=True)
            skill_file.write_text(
                "---\nname: enterprise-stid-live-lookup\ndescription: STID lookup.\n---\nBody.\n",
                encoding="utf-8",
            )
            (sibling / "enterprise-skills.yaml").write_text(
                "skills:\n"
                "  - name: enterprise-stid-live-lookup\n"
                "    description: STID lookup.\n"
                "    path: skills/engineering-data/enterprise-stid-live-lookup/SKILL.md\n",
                encoding="utf-8",
            )
            repository = {
                "repo": "equinor/neqsim-enterprise-skills",
                "catalog_path": "",
                "skill_path_glob": "skills/**/SKILL.md",
            }

            with mock.patch.object(
                install_skill, "REPO_ROOT", neqsim_root
            ), mock.patch.object(
                install_skill, "_get_default_github_branch"
            ) as mocked_branch:
                skills = install_skill._discover_github_repository_skills(repository)

        self.assertEqual(1, len(skills))
        self.assertEqual("enterprise-stid-live-lookup", skills[0]["name"])
        self.assertEqual("local", skills[0]["source"])
        self.assertEqual(str(skill_file), skills[0]["path"])
        mocked_branch.assert_not_called()

    def test_fallback_parser_reads_repository_entries(self):
        """The no-PyYAML parser should understand repository sections."""
        catalog = """
catalog_version: "1.0"
repositories:
  - repo: "owner/repo"
    catalog_path: "community-skills.yaml"
    tags: [community, public]
skills:
  - name: neqsim-direct
    description: "Direct skill"
    tags: [direct]
"""
        parsed = install_skill._parse_catalog_fallback(catalog)

        self.assertEqual("owner/repo", parsed["repositories"][0]["repo"])
        self.assertEqual(["community", "public"], parsed["repositories"][0]["tags"])
        self.assertEqual("neqsim-direct", parsed["skills"][0]["name"])
        self.assertEqual(["direct"], parsed["skills"][0]["tags"])


class FallbackFrontmatterParserTest(unittest.TestCase):
    """Regression tests for frontmatter parsing without PyYAML."""

    def test_block_sequence_frontmatter_survives_without_pyyaml(self):
        """Block lists in agent/skill frontmatter must not be dropped.

        The old fallback skipped every indented line and every key with an
        empty value, so ``required_skills`` written as a block sequence came
        back missing and required skills were never installed.
        """
        flush = """---
name: pvt-agent
required_skills:
- neqsim-fluid-quality-check
---
body
"""
        indented = """---
name: tech-agent
required_skills:
  - neqsim-document-intelligence-extraction
  - neqsim-api-patterns
---
body
"""

        with mock.patch.object(install_skill, "yaml", None):
            flush_meta = install_skill._extract_frontmatter(flush)
            indented_meta = install_skill._extract_frontmatter(indented)

        self.assertEqual(["neqsim-fluid-quality-check"], flush_meta["required_skills"])
        self.assertEqual(
            ["neqsim-document-intelligence-extraction", "neqsim-api-patterns"],
            indented_meta["required_skills"],
        )

    def test_fallback_scalars_ignore_trailing_comments(self):
        """Trailing ``# comment`` text must not leak into scalar values."""
        content = """---
name: neqsim-example
min_neqsim_version: "3.7.0"    # optional
path: skills/example/SKILL.md  # default
---
body
"""

        with mock.patch.object(install_skill, "yaml", None):
            metadata = install_skill._extract_frontmatter(content)

        self.assertEqual("3.7.0", metadata["min_neqsim_version"])
        self.assertEqual("skills/example/SKILL.md", metadata["path"])


class SkillVsCodeExportTest(unittest.TestCase):
    """Tests for the --vscode export of installed skills."""

    def test_find_workspace_root_detects_marker(self):
        """A directory containing a marker is detected as the workspace root."""
        import tempfile
        from pathlib import Path

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / ".github").mkdir()
            nested = root / "a" / "b"
            nested.mkdir(parents=True)
            found = install_skill.find_workspace_root(nested)
            self.assertEqual(root.resolve(), found.resolve())

    def test_resolve_vscode_skills_dir_prefers_explicit(self):
        """An explicit directory overrides workspace/env detection."""
        from pathlib import Path

        result = install_skill.resolve_vscode_skills_dir("custom/skills")
        self.assertEqual(Path("custom/skills").expanduser().resolve(), result)

    def test_resolve_vscode_skills_dir_uses_env(self):
        """NEQSIM_VSCODE_SKILLS_DIR is honoured when no explicit dir is given."""
        from pathlib import Path

        with mock.patch.dict(os.environ, {"NEQSIM_VSCODE_SKILLS_DIR": "env/skills"}):
            result = install_skill.resolve_vscode_skills_dir()
        self.assertEqual(Path("env/skills").expanduser().resolve(), result)

    def test_resolve_vscode_skills_dir_user_scope(self):
        """User scope targets the personal ~/.copilot/skills folder."""
        from pathlib import Path

        result = install_skill.resolve_vscode_skills_dir(scope="user")
        self.assertEqual(Path.home() / ".copilot" / "skills", result)

    def test_resolve_vscode_skills_dir_workspace_scope_is_explicit(self):
        """Workspace scope targets <workspace>/.github/skills only when requested."""
        import tempfile
        from pathlib import Path

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / ".github").mkdir()
            with mock.patch.object(
                install_skill, "find_workspace_root", return_value=root
            ):
                result = install_skill.resolve_vscode_skills_dir(scope="workspace")
            self.assertEqual((root / ".github" / "skills").resolve(), result.resolve())

    def test_export_skill_to_vscode_copies_folder(self):
        """Exporting copies the whole skill folder into <vscode_dir>/<name>."""
        import tempfile
        from pathlib import Path

        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp) / "src"
            src.mkdir()
            (src / "SKILL.md").write_text("# demo skill", encoding="utf-8")
            (src / "extra.txt").write_text("data", encoding="utf-8")
            vscode_dir = Path(tmp) / "vscode-skills"

            dest = install_skill.export_skill_to_vscode("neqsim-demo", src, vscode_dir)

            self.assertEqual((vscode_dir / "neqsim-demo").resolve(), dest.resolve())
            self.assertTrue((dest / "SKILL.md").exists())
            self.assertTrue((dest / "extra.txt").exists())

    def test_cmd_install_with_vscode_exports_and_remove_cleans_up(self):
        """A --vscode install exports the skill and remove deletes the copy."""
        import argparse
        import json
        import tempfile
        from pathlib import Path

        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            source = tmp_path / "SKILL.md"
            source.write_text(
                "---\nname: neqsim-demo\ndescription: Demo skill.\n---\n"
                "# Demo skill body with enough content.\n",
                encoding="utf-8",
            )
            install_dir = tmp_path / "installed-skills"
            manifest_file = install_dir / "installed.json"
            vscode_dir = tmp_path / "vscode-skills"
            catalog = [
                {
                    "name": "neqsim-demo",
                    "description": "Demo skill",
                    "author": "tests",
                    "source": "local",
                    "path": str(source),
                    "_source": "private",
                }
            ]

            with mock.patch.object(
                install_skill, "INSTALL_DIR", install_dir
            ), mock.patch.object(install_skill, "MANIFEST_FILE", manifest_file):
                args = argparse.Namespace(
                    name="neqsim-demo",
                    force=False,
                    vscode=True,
                    vscode_dir=str(vscode_dir),
                )
                install_skill.cmd_install(catalog, args)
                manifest = json.loads(manifest_file.read_text(encoding="utf-8"))
                exported = vscode_dir / "neqsim-demo" / "SKILL.md"
                self.assertTrue(exported.exists())
                self.assertEqual(
                    str(vscode_dir / "neqsim-demo"),
                    manifest["neqsim-demo"]["vscode_path"],
                )

                remove_args = argparse.Namespace(name="neqsim-demo")
                install_skill.cmd_remove(catalog, remove_args)
                self.assertFalse((vscode_dir / "neqsim-demo").exists())

    def test_cmd_install_with_generic_target_exports_and_remove_cleans_up(self):
        """A generic target install exports to a tool-neutral ~/.neqsim layout."""
        import argparse
        import json
        import tempfile
        from pathlib import Path

        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            source = tmp_path / "SKILL.md"
            source.write_text(
                "---\nname: neqsim-demo\ndescription: Demo skill.\n---\n"
                "# Demo skill body with enough content.\n",
                encoding="utf-8",
            )
            install_dir = tmp_path / "installed-skills"
            manifest_file = install_dir / "installed.json"
            export_root = tmp_path / "generic-export"
            catalog = [
                {
                    "name": "neqsim-demo",
                    "description": "Demo skill",
                    "author": "tests",
                    "source": "local",
                    "path": str(source),
                    "_source": "private",
                }
            ]

            with mock.patch.object(
                install_skill, "INSTALL_DIR", install_dir
            ), mock.patch.object(install_skill, "MANIFEST_FILE", manifest_file):
                args = argparse.Namespace(
                    name="neqsim-demo",
                    force=False,
                    vscode=False,
                    vscode_dir=None,
                    target=["generic"],
                    export_dir=str(export_root),
                )
                install_skill.cmd_install(catalog, args)
                manifest = json.loads(manifest_file.read_text(encoding="utf-8"))
                exported = export_root / "skills" / "neqsim-demo" / "SKILL.md"
                generic_manifest = export_root / "manifest.json"
                self.assertTrue(exported.exists())
                self.assertTrue(generic_manifest.exists())
                self.assertEqual(
                    str(export_root / "skills" / "neqsim-demo"),
                    manifest["neqsim-demo"]["exports"]["generic"],
                )

                remove_args = argparse.Namespace(name="neqsim-demo")
                install_skill.cmd_remove(catalog, remove_args)
                self.assertFalse((export_root / "skills" / "neqsim-demo").exists())

    def test_cmd_remove_all_removes_only_neqsim_installed_skills(self):
        """--all removes every manifest entry (and its exports) but no foreign folders."""
        import argparse
        import io
        import json
        import tempfile
        from contextlib import redirect_stdout
        from pathlib import Path

        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            install_dir = tmp_path / "installed-skills"
            vscode_dir = tmp_path / "copilot-skills"
            manifest = {}
            for name, source in (
                ("neqsim-core-skill", "core"),
                ("community-skill", "community"),
                ("enterprise-skill", "private"),
            ):
                (install_dir / name).mkdir(parents=True)
                (install_dir / name / "SKILL.md").write_text("s", encoding="utf-8")
                (vscode_dir / name).mkdir(parents=True)
                (vscode_dir / name / "SKILL.md").write_text("s", encoding="utf-8")
                manifest[name] = {
                    "path": str(install_dir / name / "SKILL.md"),
                    "source": source,
                    "vscode_path": str(vscode_dir / name),
                    "exports": {"vscode": str(vscode_dir / name)},
                }
            manifest_file = install_dir / "installed.json"
            manifest_file.write_text(json.dumps(manifest), encoding="utf-8")
            foreign = vscode_dir / "third-party-skill"
            foreign.mkdir()

            with mock.patch.object(
                install_skill, "INSTALL_DIR", install_dir
            ), mock.patch.object(
                install_skill, "MANIFEST_FILE", manifest_file
            ), redirect_stdout(
                io.StringIO()
            ):
                install_skill.cmd_remove(
                    [],
                    argparse.Namespace(
                        name=None, all=True, source="community", yes=True, dry_run=False
                    ),
                )
                remaining = json.loads(manifest_file.read_text(encoding="utf-8"))
                self.assertEqual(
                    ["enterprise-skill", "neqsim-core-skill"], sorted(remaining)
                )
                self.assertFalse((vscode_dir / "community-skill").exists())

                install_skill.cmd_remove(
                    [],
                    argparse.Namespace(
                        name=None, all=True, source="all", yes=True, dry_run=False
                    ),
                )

            self.assertEqual({}, json.loads(manifest_file.read_text(encoding="utf-8")))
            for name in ("neqsim-core-skill", "community-skill", "enterprise-skill"):
                self.assertFalse((install_dir / name).exists())
                self.assertFalse((vscode_dir / name).exists())
            self.assertTrue(foreign.exists())

    def test_cmd_export_installed_skill_to_generic(self):
        """An installed skill can be exported later without reinstalling."""
        import argparse
        import json
        import tempfile
        from pathlib import Path

        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            install_dir = tmp_path / "installed-skills"
            source_dir = install_dir / "neqsim-demo"
            source_dir.mkdir(parents=True)
            skill_file = source_dir / "SKILL.md"
            skill_file.write_text(
                "# Demo skill body with enough content.\n", encoding="utf-8"
            )
            manifest_file = install_dir / "installed.json"
            manifest_file.write_text(
                json.dumps(
                    {"neqsim-demo": {"path": str(skill_file), "source": "private"}}
                ),
                encoding="utf-8",
            )
            export_root = tmp_path / "generic-export"

            with mock.patch.object(install_skill, "MANIFEST_FILE", manifest_file):
                args = argparse.Namespace(
                    name="neqsim-demo",
                    target=["generic"],
                    vscode=False,
                    vscode_dir=None,
                    export_dir=str(export_root),
                )
                install_skill.cmd_export([], args)
                exported = export_root / "skills" / "neqsim-demo" / "SKILL.md"
                self.assertTrue(exported.exists())

    def test_cmd_install_existing_skill_reconciles_requested_export(self):
        """Installing an existing skill with a target restores the export."""
        import argparse
        import json
        import tempfile
        from pathlib import Path

        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            install_dir = tmp_path / "installed-skills"
            source_dir = install_dir / "neqsim-demo"
            source_dir.mkdir(parents=True)
            skill_file = source_dir / "SKILL.md"
            skill_file.write_text("# Demo skill body.\n", encoding="utf-8")
            manifest_file = install_dir / "installed.json"
            manifest_file.write_text(
                json.dumps(
                    {"neqsim-demo": {"path": str(skill_file), "source": "private"}}
                ),
                encoding="utf-8",
            )
            export_root = tmp_path / "generic-export"
            catalog = [
                {"name": "neqsim-demo", "source": "local", "path": str(skill_file)}
            ]

            with mock.patch.object(install_skill, "MANIFEST_FILE", manifest_file):
                args = argparse.Namespace(
                    name="neqsim-demo",
                    force=False,
                    vscode=False,
                    vscode_dir=None,
                    target=["generic"],
                    export_dir=str(export_root),
                )
                install_skill.cmd_install(catalog, args)
                self.assertTrue(
                    (export_root / "skills" / "neqsim-demo" / "SKILL.md").exists()
                )

    def test_cmd_export_exits_when_requested_export_fails(self):
        """Explicit export failures should return a non-zero command result."""
        import argparse
        import json
        import tempfile
        from pathlib import Path

        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            install_dir = tmp_path / "installed-skills"
            source_dir = install_dir / "neqsim-demo"
            source_dir.mkdir(parents=True)
            skill_file = source_dir / "SKILL.md"
            skill_file.write_text("# Demo skill body.\n", encoding="utf-8")
            manifest_file = install_dir / "installed.json"
            manifest_file.write_text(
                json.dumps(
                    {"neqsim-demo": {"path": str(skill_file), "source": "private"}}
                ),
                encoding="utf-8",
            )

            with mock.patch.object(
                install_skill, "MANIFEST_FILE", manifest_file
            ), mock.patch.object(
                install_skill, "export_skill_to_generic", side_effect=OSError("boom")
            ):
                args = argparse.Namespace(
                    name="neqsim-demo",
                    target=["generic"],
                    vscode=False,
                    vscode_dir=None,
                    export_dir=str(tmp_path / "generic-export"),
                )
                with self.assertRaises(SystemExit):
                    install_skill.cmd_export([], args)

    def test_cmd_install_supports_git_source(self):
        """A direct source: git skill installs through the git helper."""
        import argparse
        import json
        import tempfile
        from pathlib import Path

        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            install_dir = tmp_path / "installed-skills"
            manifest_file = install_dir / "installed.json"
            catalog = [
                {
                    "name": "neqsim-git-demo",
                    "description": "Demo git skill",
                    "author": "tests",
                    "source": "git",
                    "auth": "git-credential-manager",
                    "url": "https://git.internal/skills.git",
                    "path": "skills/demo/SKILL.md",
                    "_source": "private",
                }
            ]
            args = argparse.Namespace(
                name="neqsim-git-demo", force=False, vscode=False, vscode_dir=None
            )
            content = (
                b"---\nname: neqsim-git-demo\ndescription: Demo.\n---\n"
                b"# Demo skill body with enough content.\n"
            )

            def _fake_clone(entry, destination):
                destination.mkdir(parents=True, exist_ok=True)
                (destination / "skills" / "demo").mkdir(parents=True, exist_ok=True)
                (destination / "skills" / "demo" / "SKILL.md").write_bytes(content)
                return "main"

            with mock.patch.object(
                install_skill, "INSTALL_DIR", install_dir
            ), mock.patch.object(
                install_skill, "MANIFEST_FILE", manifest_file
            ), mock.patch.object(
                install_skill, "_clone_git_repository", side_effect=_fake_clone
            ):
                install_skill.cmd_install(catalog, args)

            manifest = json.loads(manifest_file.read_text(encoding="utf-8"))
            self.assertEqual("git", manifest["neqsim-git-demo"]["source_type"])
            self.assertEqual(
                "git-credential-manager", manifest["neqsim-git-demo"]["auth"]
            )
            self.assertEqual(
                "https://git.internal/skills.git", manifest["neqsim-git-demo"]["url"]
            )

    def test_local_package_skill_copies_whole_folder_and_pip_installs(self):
        """A skill with a sibling pyproject.toml installs its whole package and pip-installs it."""
        import argparse
        import json
        import tempfile
        from pathlib import Path

        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            install_dir = tmp_path / "installed-skills"
            manifest_file = install_dir / "installed.json"

            package_source = tmp_path / "source-repo" / "demo-package-skill"
            (package_source / "src" / "demo_package_skill").mkdir(parents=True)
            skill_file = package_source / "SKILL.md"
            skill_file.write_text(
                "---\nname: demo-package-skill\ndescription: Demo.\n---\n"
                "# Demo package skill body with enough content.\n",
                encoding="utf-8",
            )
            (package_source / "pyproject.toml").write_text(
                '[project]\nname = "demo-package-skill"\nversion = "0.1.0"\n',
                encoding="utf-8",
            )
            (package_source / "src" / "demo_package_skill" / "__init__.py").write_text(
                "", encoding="utf-8"
            )

            catalog = [
                {
                    "name": "demo-package-skill",
                    "description": "Demo package skill",
                    "source": "local",
                    "path": str(skill_file),
                    "_source": "community",
                }
            ]
            args = argparse.Namespace(
                name="demo-package-skill", force=False, vscode=False, vscode_dir=None
            )

            with mock.patch.object(
                install_skill, "INSTALL_DIR", install_dir
            ), mock.patch.object(
                install_skill, "MANIFEST_FILE", manifest_file
            ), mock.patch.object(
                install_skill.subprocess, "check_output"
            ) as mocked_pip:
                install_skill.cmd_install(catalog, args)

            dest_dir = install_dir / "demo-package-skill"
            self.assertTrue((dest_dir / "pyproject.toml").exists())
            self.assertTrue(
                (dest_dir / "src" / "demo_package_skill" / "__init__.py").exists()
            )
            self.assertTrue(mocked_pip.called)
            pip_cmd = mocked_pip.call_args[0][0]
            self.assertEqual(install_skill.sys.executable, pip_cmd[0])
            self.assertIn("-e", pip_cmd)

            manifest = json.loads(manifest_file.read_text(encoding="utf-8"))
            self.assertEqual(
                str(dest_dir / "SKILL.md"), manifest["demo-package-skill"]["path"]
            )

    def test_local_markdown_only_skill_still_copies_single_file(self):
        """A skill with no pyproject.toml keeps the existing single-file install behaviour."""
        import argparse
        import json
        import tempfile
        from pathlib import Path

        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            install_dir = tmp_path / "installed-skills"
            manifest_file = install_dir / "installed.json"

            source_dir = tmp_path / "source-repo" / "demo-md-skill"
            source_dir.mkdir(parents=True)
            skill_file = source_dir / "SKILL.md"
            skill_file.write_text(
                "---\nname: demo-md-skill\ndescription: Demo.\n---\n"
                "# Demo markdown-only skill body with enough content.\n",
                encoding="utf-8",
            )
            (source_dir / "README.md").write_text("readme", encoding="utf-8")

            catalog = [
                {
                    "name": "demo-md-skill",
                    "description": "Demo markdown-only skill",
                    "source": "local",
                    "path": str(skill_file),
                    "_source": "community",
                }
            ]
            args = argparse.Namespace(
                name="demo-md-skill", force=False, vscode=False, vscode_dir=None
            )

            with mock.patch.object(
                install_skill, "INSTALL_DIR", install_dir
            ), mock.patch.object(
                install_skill, "MANIFEST_FILE", manifest_file
            ), mock.patch.object(
                install_skill.subprocess, "check_output"
            ) as mocked_pip:
                install_skill.cmd_install(catalog, args)

            dest_dir = install_dir / "demo-md-skill"
            self.assertTrue((dest_dir / "SKILL.md").exists())
            self.assertFalse((dest_dir / "README.md").exists())
            self.assertFalse(mocked_pip.called)

    def test_pip_install_failure_is_reported_but_not_fatal(self):
        """A failed pip build should warn but still leave the skill installed."""
        import argparse
        import json
        import subprocess
        import tempfile
        from pathlib import Path

        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            install_dir = tmp_path / "installed-skills"
            manifest_file = install_dir / "installed.json"

            package_source = tmp_path / "source-repo" / "demo-broken-skill"
            package_source.mkdir(parents=True)
            skill_file = package_source / "SKILL.md"
            skill_file.write_text(
                "---\nname: demo-broken-skill\ndescription: Demo.\n---\n"
                "# Demo body with enough content for the check.\n",
                encoding="utf-8",
            )
            (package_source / "pyproject.toml").write_text(
                '[project]\nname = "demo-broken-skill"\nversion = "0.1.0"\n',
                encoding="utf-8",
            )

            catalog = [
                {
                    "name": "demo-broken-skill",
                    "description": "Demo broken skill",
                    "source": "local",
                    "path": str(skill_file),
                    "_source": "community",
                }
            ]
            args = argparse.Namespace(
                name="demo-broken-skill", force=False, vscode=False, vscode_dir=None
            )

            with mock.patch.object(
                install_skill, "INSTALL_DIR", install_dir
            ), mock.patch.object(
                install_skill, "MANIFEST_FILE", manifest_file
            ), mock.patch.object(
                install_skill.subprocess,
                "check_output",
                side_effect=subprocess.CalledProcessError(1, "pip"),
            ):
                result = install_skill.cmd_install(catalog, args)

            self.assertIsNone(result)
            manifest = json.loads(manifest_file.read_text(encoding="utf-8"))
            self.assertIn("demo-broken-skill", manifest)

    def test_min_neqsim_version_mismatch_is_reported(self):
        """A skill needing a newer NeqSim should warn and record the mismatch."""
        skill = {"name": "neqsim-needs-new", "min_neqsim_version": "9.9.9"}
        with mock.patch.object(
            install_skill, "_installed_neqsim_version", return_value="3.7.0"
        ):
            ok = install_skill._check_min_neqsim_version(skill, "neqsim-needs-new")
        self.assertFalse(ok)

    def test_min_neqsim_version_satisfied(self):
        """An installed NeqSim at or above the minimum should pass."""
        skill = {"name": "neqsim-ok", "min_neqsim_version": "3.7.0"}
        with mock.patch.object(
            install_skill, "_installed_neqsim_version", return_value="3.18.0"
        ):
            ok = install_skill._check_min_neqsim_version(skill, "neqsim-ok")
        self.assertTrue(ok)

    def test_min_neqsim_version_absent_package_is_reported(self):
        """No neqsim package at all should be reported for a skill that needs one."""
        skill = {"name": "neqsim-needs-any", "min_neqsim_version": "3.7.0"}
        with mock.patch.object(
            install_skill, "_installed_neqsim_version", return_value=None
        ):
            ok = install_skill._check_min_neqsim_version(skill, "neqsim-needs-any")
        self.assertFalse(ok)

    def test_skill_without_min_version_is_always_compatible(self):
        """A skill that declares no minimum must never be flagged."""
        with mock.patch.object(
            install_skill, "_installed_neqsim_version", return_value=None
        ) as probe:
            ok = install_skill._check_min_neqsim_version({"name": "x"}, "x")
        self.assertTrue(ok)
        probe.assert_not_called()

    def test_parse_version_handles_suffixes_and_short_versions(self):
        """Version parsing should tolerate suffixes and missing components."""
        self.assertEqual((3, 18, 0), install_skill._parse_version("3.18.0"))
        self.assertEqual((3, 18, 0), install_skill._parse_version("3.18"))
        self.assertEqual((3, 18, 1), install_skill._parse_version("3.18.1rc2"))
        self.assertLess(
            install_skill._parse_version("3.7.0"),
            install_skill._parse_version("3.18.0"),
        )

    def test_cmd_doctor_reports_sso_brokers_without_secrets(self):
        """Doctor output should mention brokers, not token values."""
        import argparse
        import io
        from contextlib import redirect_stdout

        status = {
            "github_cli": {"available": True, "detail": "available"},
            "git": {"available": True, "detail": "available"},
            "github_token_env": {"available": True, "detail": "set"},
            "private_skill_token_env": {"available": False, "detail": "not set"},
            "private_catalog": {
                "available": True,
                "detail": "~/.neqsim/private-skills.yaml",
            },
        }
        stream = io.StringIO()
        with mock.patch.object(
            install_skill, "get_enterprise_auth_status", return_value=status
        ), redirect_stdout(stream):
            install_skill.cmd_doctor([], argparse.Namespace())

        output = stream.getvalue()
        self.assertIn("gh auth login --web", output)
        self.assertIn("git-credential-manager", output)
        self.assertIn("GitHub CLI / browser SSO available", output)
        self.assertNotIn("GITHUB_TOKEN", output)
        self.assertNotIn("secret", output.lower())


class InstallAllSkillsTest(unittest.TestCase):
    """Regression tests for `neqsim skill install --all` and source filtering."""

    @staticmethod
    def _args(**overrides):
        import argparse

        base = dict(
            name=None,
            all=False,
            source="all",
            force=False,
            vscode=False,
            target=None,
            vscode_scope="user",
            vscode_dir=None,
            export_dir=None,
        )
        base.update(overrides)
        return argparse.Namespace(**base)

    def test_all_installs_every_catalog_skill(self):
        """--all iterates the whole catalog and installs each skill once."""
        skills = [
            {"name": "alpha", "_source": "community"},
            {"name": "beta", "_source": "community"},
        ]
        with mock.patch.object(
            install_skill, "load_manifest", return_value={}
        ), mock.patch.object(
            install_skill, "_install_skill_record", return_value=True
        ) as record:
            install_skill.cmd_install(skills, self._args(all=True))
        installed = [call.args[0]["name"] for call in record.call_args_list]
        self.assertEqual(["alpha", "beta"], installed)

    def test_all_source_filter_limits_to_matching_source(self):
        """--source private installs only private-sourced skills."""
        skills = [
            {"name": "alpha", "_source": "community"},
            {"name": "priv", "_source": "private"},
        ]
        with mock.patch.object(
            install_skill, "load_manifest", return_value={}
        ), mock.patch.object(
            install_skill, "_install_skill_record", return_value=True
        ) as record:
            install_skill.cmd_install(skills, self._args(all=True, source="private"))
        installed = [call.args[0]["name"] for call in record.call_args_list]
        self.assertEqual(["priv"], installed)

    def test_all_deduplicates_repeated_names(self):
        """A skill appearing twice in the catalog is installed only once."""
        skills = [
            {"name": "alpha", "_source": "community"},
            {"name": "alpha", "_source": "community"},
        ]
        with mock.patch.object(
            install_skill, "load_manifest", return_value={}
        ), mock.patch.object(
            install_skill, "_install_skill_record", return_value=True
        ) as record:
            install_skill.cmd_install(skills, self._args(all=True))
        self.assertEqual(1, record.call_count)

    def test_all_nonzero_exit_when_a_skill_fails(self):
        """A failing skill makes the bulk install exit non-zero."""
        skills = [{"name": "alpha", "_source": "community"}]
        with mock.patch.object(
            install_skill, "load_manifest", return_value={}
        ), mock.patch.object(
            install_skill, "_install_skill_record", return_value=False
        ):
            with self.assertRaises(SystemExit) as ctx:
                install_skill.cmd_install(skills, self._args(all=True))
        self.assertEqual(1, ctx.exception.code)

    def test_missing_name_without_all_errors_with_guidance(self):
        """Omitting the name without --all fails with a helpful message."""
        import io
        from contextlib import redirect_stdout

        stream = io.StringIO()
        with redirect_stdout(stream):
            with self.assertRaises(SystemExit) as ctx:
                install_skill.cmd_install([], self._args())
        self.assertEqual(1, ctx.exception.code)
        self.assertIn("--all", stream.getvalue())


class SkillPackageInstallTest(unittest.TestCase):
    """Tests for pip-install skipping, deferral, and on-first-use installs."""

    def setUp(self):
        install_skill._BATCH_PACKAGE_INSTALLS[0] = False
        del install_skill._PENDING_PACKAGE_INSTALLS[:]
        del install_skill._INSTALLED_DIST_NAMES[:]

    tearDown = setUp

    @staticmethod
    def _args(**overrides):
        import argparse

        base = dict(no_pip=False)
        base.update(overrides)
        return argparse.Namespace(**base)

    def _package_dir(self, tmp_path, deps="[]"):
        from pathlib import Path

        dest_dir = Path(tmp_path) / "demo-package-skill"
        dest_dir.mkdir(parents=True)
        (dest_dir / "pyproject.toml").write_text(
            '[project]\nname = "demo-package-skill"\nversion = "0.1.0"\n'
            f"dependencies = {deps}\n",
            encoding="utf-8",
        )
        return dest_dir

    def test_unchanged_package_skips_pip(self):
        """A reinstall with identical pyproject metadata does not re-run pip."""
        import tempfile

        with tempfile.TemporaryDirectory() as tmp:
            dest_dir = self._package_dir(tmp)
            sha = install_skill._sha256_file(dest_dir / "pyproject.toml")
            previous = {"package_installed": True, "package_sha256": sha}
            with mock.patch.object(install_skill, "_pip_install_skill_package") as pip:
                result = install_skill._handle_skill_package(
                    "demo-package-skill", dest_dir, self._args(), previous
                )
        self.assertEqual((sha, True, False), result)
        self.assertFalse(pip.called)

    def test_changed_dependencies_trigger_pip(self):
        """A changed pyproject (new dependency) reinstalls the package."""
        import tempfile

        with tempfile.TemporaryDirectory() as tmp:
            dest_dir = self._package_dir(tmp, deps='["requests"]')
            previous = {"package_installed": True, "package_sha256": "stale"}
            with mock.patch.object(
                install_skill, "_pip_install_skill_package", return_value=True
            ) as pip:
                _sha, installed, pending = install_skill._handle_skill_package(
                    "demo-package-skill", dest_dir, self._args(), previous
                )
        self.assertTrue(installed)
        self.assertFalse(pending)
        self.assertTrue(pip.called)

    def test_no_pip_defers_the_package(self):
        """--no-pip records the package as pending instead of installing it."""
        import tempfile

        with tempfile.TemporaryDirectory() as tmp:
            dest_dir = self._package_dir(tmp)
            with mock.patch.object(install_skill, "_pip_install_skill_package") as pip:
                _sha, installed, pending = install_skill._handle_skill_package(
                    "demo-package-skill", dest_dir, self._args(no_pip=True), {}
                )
        self.assertFalse(installed)
        self.assertTrue(pending)
        self.assertFalse(pip.called)

    def test_batch_mode_installs_all_packages_in_one_pip_call(self):
        """Bulk installs queue packages and install them in a single pip pass."""
        import tempfile

        with tempfile.TemporaryDirectory() as tmp:
            dest_dir = self._package_dir(tmp)
            install_skill.begin_package_install_batch()
            _sha, installed, pending = install_skill._handle_skill_package(
                "demo-package-skill", dest_dir, self._args(), {}
            )
            self.assertFalse(installed)
            self.assertTrue(pending)
            with mock.patch.object(
                install_skill.subprocess, "check_output"
            ) as pip, mock.patch.object(
                install_skill, "load_manifest", return_value={}
            ), mock.patch.object(
                install_skill, "save_manifest"
            ):
                failed = install_skill.flush_package_install_batch()
        self.assertEqual([], failed)
        self.assertEqual(1, pip.call_count)
        self.assertIn("-e", pip.call_args[0][0])

    def test_ensure_skips_when_package_already_importable(self):
        """`skill ensure` is a no-op when the distribution is already installed."""
        import tempfile

        with tempfile.TemporaryDirectory() as tmp:
            dest_dir = self._package_dir(tmp)
            manifest = {"demo-package-skill": {"path": str(dest_dir / "SKILL.md")}}
            with mock.patch.object(
                install_skill,
                "_installed_distribution_names",
                return_value={"demo-package-skill"},
            ), mock.patch.object(install_skill, "_pip_install_skill_package") as pip:
                ok = install_skill.ensure_skill_package("demo-package-skill", manifest)
        self.assertTrue(ok)
        self.assertFalse(pip.called)

    def test_ensure_installs_a_deferred_package_on_first_use(self):
        """`skill ensure` installs a package that --no-pip deferred."""
        import tempfile

        with tempfile.TemporaryDirectory() as tmp:
            dest_dir = self._package_dir(tmp)
            manifest = {
                "demo-package-skill": {
                    "path": str(dest_dir / "SKILL.md"),
                    "package_pending": True,
                }
            }
            with mock.patch.object(
                install_skill, "_installed_distribution_names", return_value=set()
            ), mock.patch.object(
                install_skill, "_pip_install_skill_package", return_value=True
            ) as pip, mock.patch.object(
                install_skill, "save_manifest"
            ):
                ok = install_skill.ensure_skill_package("demo-package-skill", manifest)
        self.assertTrue(ok)
        self.assertTrue(pip.called)
        self.assertTrue(manifest["demo-package-skill"]["package_installed"])
        self.assertFalse(manifest["demo-package-skill"]["package_pending"])

    def test_batch_is_chunked_to_fit_a_command_line(self):
        """Many packages are split across pip calls so Windows' 32k limit holds."""
        items = [
            (f"skill-{i}", "C:/Users/demo/.neqsim/skills/skill-%03d" % i)
            for i in range(400)
        ]
        chunks = install_skill._chunk_package_items(items)
        self.assertGreater(len(chunks), 1)
        self.assertEqual(len(items), sum(len(chunk) for chunk in chunks))
        for chunk in chunks:
            command_chars = sum(len(str(dest)) + 10 for _name, dest in chunk)
            self.assertLessEqual(command_chars, 16000 + len(str(items[0][1])) + 10)

    def test_bulk_failure_falls_back_to_one_skill_at_a_time(self):
        """A failing bulk pip call retries each skill individually."""
        items = [("alpha", "/skills/alpha"), ("beta", "/skills/beta")]
        with mock.patch.object(
            install_skill, "_pip_install_package_chunk", return_value=False
        ), mock.patch.object(
            install_skill, "_pip_install_skill_package", side_effect=[True, False]
        ) as pip:
            failed = install_skill._pip_install_skill_packages(items)
        self.assertEqual(["beta"], failed)
        self.assertEqual(2, pip.call_count)


if __name__ == "__main__":
    unittest.main()
