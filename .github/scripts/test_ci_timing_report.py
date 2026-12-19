"""Unit tests for ci_timing_report.py aggregation, badge and markdown output."""

from __future__ import annotations

import datetime as dt
import importlib.util
import sys
import unittest
import urllib.parse
from pathlib import Path

SCRIPT = Path(__file__).resolve().with_name("ci_timing_report.py")
SPEC = importlib.util.spec_from_file_location("ci_timing_report", SCRIPT)
timing = importlib.util.module_from_spec(SPEC)
sys.modules["ci_timing_report"] = timing
SPEC.loader.exec_module(timing)

CORE = ".github/workflows/core-run-build-test-and-javadoc.yml"
OTHER = ".github/workflows/other.yml"


def ts(value: str) -> int:
    return int(dt.datetime.fromisoformat(value).timestamp())


def record(path: str, sha: str, created: str, minutes: float, conclusion: str = "success", name: str | None = None) -> dict:
    start = ts(created)
    return {
        "id": abs(hash((path, sha, created, minutes))),
        "path": path,
        "name": name or path,
        "head_sha": sha,
        "created": start,
        "updated": start + int(minutes * 60),
        "conclusion": conclusion,
    }


class PassingHeadTest(unittest.TestCase):
    def test_passing_head_requires_core_success_and_no_failed_workflow(self):
        records = [
            record(CORE, "pass-a", "2026-12-15T10:00:00Z", 60),
            record(OTHER, "pass-a", "2026-12-15T10:00:00Z", 10),
            record(CORE, "pass-b", "2026-12-15T11:00:00Z", 90),
            record(OTHER, "pass-b", "2026-12-15T11:00:00Z", 5),
            record(CORE, "failed", "2026-12-15T12:00:00Z", 60),
            record(OTHER, "failed", "2026-12-15T12:00:00Z", 10, conclusion="failure"),
            record(OTHER, "no-core", "2026-12-15T13:00:00Z", 10),
            record(CORE, "cancelled", "2026-12-15T14:00:00Z", 60),
            record(OTHER, "cancelled", "2026-12-15T14:00:00Z", 10, conclusion="cancelled"),
        ]
        rows = timing.passing_head_rows(records)
        self.assertEqual([minutes for _created, minutes in rows], [60.0, 90.0])

    def test_report_windows_weekly_buckets_and_delta(self):
        records = [
            record(CORE, "pass-a", "2026-12-15T10:00:00Z", 60),
            record(OTHER, "pass-a", "2026-12-15T10:00:00Z", 10),
            record(CORE, "pass-b", "2026-12-15T11:00:00Z", 90),
            record(OTHER, "pass-b", "2026-12-15T11:00:00Z", 5),
            record(CORE, "older", "2026-12-08T10:00:00Z", 120),
            record(OTHER, "older", "2026-12-08T10:00:00Z", 10),
        ]
        now = ts("2026-12-18T00:00:00Z")
        report = timing.build_report(records, now, 28)
        recent = report["passing_heads"]["recent_7d"]
        self.assertEqual(recent["n"], 2)
        self.assertEqual(recent["median_min"], 75.0)
        self.assertEqual(recent["p90_min"], 87.0)
        self.assertEqual(recent["previous"]["n"], 1)
        self.assertEqual(recent["previous"]["median_min"], 120.0)
        weeks = {row["week_start"]: row for row in report["passing_heads"]["weekly"]}
        self.assertEqual(sorted(weeks), ["2026-12-07", "2026-12-14"])
        self.assertEqual(weeks["2026-12-14"]["n"], 2)
        self.assertEqual(weeks["2026-12-07"]["median_min"], 120.0)
        self.assertEqual(report["main_workflow"]["recent_7d"]["n"], 2)

    def test_badge_messages_and_colors(self):
        self.assertEqual(timing.badge_for(None)["message"], "n/a")
        self.assertEqual(timing.badge_for(None)["color"], "lightgrey")
        self.assertEqual(timing.badge_for(30.4)["message"], "30 min")
        self.assertEqual(timing.badge_for(30.4)["color"], "brightgreen")
        self.assertEqual(timing.badge_for(68.2)["color"], "green")
        self.assertEqual(timing.badge_for(100.0)["color"], "yellow")
        self.assertEqual(timing.badge_for(150.0)["color"], "orange")

    def test_markdown_summary_tables_and_escaping(self):
        records = [
            record(CORE, "pass-a", "2026-12-15T10:00:00Z", 60),
            record(OTHER, "pass-a", "2026-12-15T10:00:00Z", 10, name="A | B"),
            record(OTHER, "pass-b", "2026-12-15T11:00:00Z", 12, name="A | B"),
            record(OTHER, "pass-c", "2026-12-15T12:00:00Z", 14, name="A | B"),
        ]
        report = timing.build_report(records, ts("2026-12-18T00:00:00Z"), 28)
        markdown = timing.render_markdown(report)
        self.assertIn("| Week starting | Passing heads | Median | p90 |", markdown)
        self.assertIn("| 2026-12-14 | 1 | 60 min | 60 min |", markdown)
        self.assertIn("A \\| B", markdown)
        self.assertIn("Passing pull-request heads, last 7 days:** 60 min median", markdown)


class FetchWindowTest(unittest.TestCase):
    def test_fetch_interval_splits_windows_above_result_cap(self):
        calls: list[str] = []

        def fake_api_get(url: str, _token):
            calls.append(url)
            created = urllib.parse.parse_qs(urllib.parse.urlparse(url).query).get("created", [""])[0]
            if created == "2026-12-18T00:00:00Z..2026-12-18T23:59:59Z":
                return {"total_count": 1500, "workflow_runs": []}
            return {
                "total_count": 1,
                "workflow_runs": [
                    {
                        "id": len(calls),
                        "path": ".github/workflows/other.yml",
                        "name": "Other",
                        "head_sha": "abc",
                        "created_at": "2026-12-18T01:00:00Z",
                        "updated_at": "2026-12-18T01:05:00Z",
                        "status": "completed",
                        "conclusion": "success",
                        "run_attempt": 1,
                    }
                ],
            }

        original = timing.api_get
        timing.api_get = fake_api_get
        try:
            records = timing._fetch_interval(
                "equinor/neqsim",
                None,
                dt.datetime(2026, 12, 18, tzinfo=dt.UTC),
                dt.datetime(2026, 12, 18, 23, 59, 59, tzinfo=dt.UTC),
            )
        finally:
            timing.api_get = original
        self.assertEqual(len(records), 2)
        self.assertGreaterEqual(len(calls), 3)

    def test_convert_run_keeps_only_completed_first_attempts(self):
        run = {
            "id": 1,
            "path": ".github/workflows/other.yml",
            "name": "Other",
            "head_sha": "abc",
            "created_at": "2026-12-18T01:00:00Z",
            "updated_at": "2026-12-18T01:05:00Z",
            "status": "completed",
            "conclusion": "success",
            "run_attempt": 2,
        }
        self.assertIsNone(timing.convert_run(run))
        run["run_attempt"] = 1
        run["status"] = "in_progress"
        self.assertIsNone(timing.convert_run(run))
        run["status"] = "completed"
        self.assertEqual(timing.convert_run(run)["path"], ".github/workflows/other.yml")


if __name__ == "__main__":
    unittest.main()
