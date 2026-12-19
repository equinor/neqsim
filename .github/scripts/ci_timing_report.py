"""Summarize pull-request CI run time from the GitHub Actions API.

Fetches completed ``pull_request`` workflow runs for a rolling window, computes
the wall time of passing pull-request heads and per-workflow medians, writes a
shields.io endpoint badge JSON, and appends a markdown summary to the GitHub
step summary.
"""

from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from collections import defaultdict
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path

API_ROOT = "https://api.github.com"
WORKFLOW_PREFIX = ".github/workflows/"
CORE_WORKFLOW = ".github/workflows/core-run-build-test-and-javadoc.yml"
MAX_PAGES_PER_QUERY = 10  # a filtered workflow-runs query returns at most 1,000 results
DAY = 86400


def _parse_timestamp(value: str | None) -> int | None:
    if not value:
        return None
    try:
        return int(dt.datetime.fromisoformat(value).timestamp())
    except ValueError:
        return None


def api_get(url: str, token: str | None):
    """GET a GitHub API URL as JSON, retrying rate limits and transient errors."""
    headers = {
        "User-Agent": "neqsim-ci-timing-report/1.0",
        "Accept": "application/vnd.github+json",
        "X-GitHub-Api-Version": "2022-11-28",
    }
    if token:
        headers["Authorization"] = f"Bearer {token}"
    last_error: Exception | None = None
    for attempt in range(4):
        request = urllib.request.Request(url, headers=headers)
        try:
            with urllib.request.urlopen(request, timeout=40) as response:
                return json.loads(response.read().decode("utf-8", "replace"))
        except urllib.error.HTTPError as err:
            last_error = err
            if err.code in (403, 429):
                retry_after = err.headers.get("Retry-After")
                wait = float(retry_after) if retry_after else 15 * (attempt + 1)
                if err.code == 403 and not retry_after:
                    body = err.read().decode("utf-8", "replace")
                    if "rate limit" not in body.lower():
                        raise RuntimeError(f"GitHub request failed: {url}: {err}") from err
                time.sleep(min(wait, 60))
                continue
            if err.code >= 500:
                time.sleep(4 * (attempt + 1))
                continue
            raise RuntimeError(f"GitHub request failed: {url}: {err}") from err
        except Exception as err:  # noqa: BLE001 - retry transient network errors
            last_error = err
            time.sleep(3 + attempt * 4)
    raise RuntimeError(f"GitHub request failed: {url}: {last_error}")


def convert_run(run: dict) -> dict | None:
    """Keep completed first-attempt pull-request runs of repository workflows."""
    path = run.get("path") or ""
    if run.get("status") != "completed" or not path.startswith(WORKFLOW_PREFIX):
        return None
    if int(run.get("run_attempt") or 1) != 1:
        return None
    created = _parse_timestamp(run.get("created_at"))
    updated = _parse_timestamp(run.get("updated_at"))
    if created is None or updated is None or updated <= created:
        return None
    return {
        "id": run.get("id"),
        "path": path,
        "name": run.get("name") or path,
        "head_sha": run.get("head_sha") or "",
        "created": created,
        "updated": updated,
        "conclusion": run.get("conclusion") or "unknown",
    }


def _runs_url(repo: str, window: str, page: int) -> str:
    query = urllib.parse.urlencode(
        {"event": "pull_request", "created": window, "per_page": 100, "page": page}
    )
    return f"{API_ROOT}/repos/{repo}/actions/runs?{query}"


def _fetch_interval(
    repo: str, token: str | None, start: dt.datetime, end: dt.datetime
) -> list[dict]:
    """Fetch one created range, splitting it when the 1,000-result cap applies."""
    window = f"{start:%Y-%m-%dT%H:%M:%SZ}..{end:%Y-%m-%dT%H:%M:%SZ}"
    records: list[dict] = []
    total: int | None = None
    for page in range(1, MAX_PAGES_PER_QUERY + 1):
        payload = api_get(_runs_url(repo, window, page), token)
        if total is None:
            total = int(payload.get("total_count") or 0)
            if total > 1000 and (end - start).total_seconds() > 3600:
                middle = start + (end - start) / 2
                return _fetch_interval(repo, token, start, middle) + _fetch_interval(
                    repo, token, middle, end
                )
        items = payload.get("workflow_runs") or []
        for item in items:
            record = convert_run(item)
            if record:
                records.append(record)
        if len(items) < 100:
            break
    return records


def fetch_runs_between(
    repo: str,
    token: str | None,
    start_day: dt.date,
    end_day: dt.date,
    workers: int = 4,
) -> list[dict]:
    """Fetch completed pull_request workflow runs created in the date range (UTC)."""
    days = []
    day = start_day
    while day <= end_day:
        days.append(dt.datetime(day.year, day.month, day.day, tzinfo=dt.UTC))
        day += dt.timedelta(days=1)

    def fetch_day(day_start: dt.datetime) -> list[dict]:
        day_end = day_start + dt.timedelta(days=1) - dt.timedelta(seconds=1)
        return _fetch_interval(repo, token, day_start, day_end)

    by_id: dict[int, dict] = {}
    with ThreadPoolExecutor(max_workers=max(1, workers)) as pool:
        futures = [pool.submit(fetch_day, item) for item in days]
        for future in as_completed(futures):
            for record in future.result():
                if record.get("id") is not None:
                    by_id[record["id"]] = record
    return sorted(by_id.values(), key=lambda record: record["created"])


def quantile(values: list[float], fraction: float) -> float | None:
    if not values:
        return None
    ordered = sorted(values)
    if len(ordered) == 1:
        return ordered[0]
    position = (len(ordered) - 1) * fraction
    low = int(position)
    high = min(low + 1, len(ordered) - 1)
    return ordered[low] + (ordered[high] - ordered[low]) * (position - low)


def summarize(values: list[float]) -> dict:
    median = quantile(values, 0.5)
    p90 = quantile(values, 0.9)
    return {
        "n": len(values),
        "median_min": None if median is None else round(median, 1),
        "p90_min": None if p90 is None else round(p90, 1),
    }


def week_start(timestamp: int) -> str:
    day = dt.datetime.fromtimestamp(timestamp, dt.UTC).date()
    return (day - dt.timedelta(days=day.weekday())).isoformat()


def weekly_series(rows: list[tuple[int, float]]) -> list[dict]:
    buckets: dict[str, list[float]] = defaultdict(list)
    for created, minutes in rows:
        buckets[week_start(created)].append(minutes)
    series = []
    for week, values in sorted(buckets.items()):
        summary = summarize(values)
        series.append(
            {
                "week_start": week,
                "n": summary["n"],
                "median_min": summary["median_min"],
                "p90_min": summary["p90_min"],
            }
        )
    return series


def passing_head_rows(records: list[dict]) -> list[tuple[int, float]]:
    """Wall time per passing PR head: every triggered workflow succeeded."""
    by_sha: dict[str, list[dict]] = defaultdict(list)
    for record in records:
        if record["head_sha"]:
            by_sha[record["head_sha"]].append(record)
    rows: list[tuple[int, float]] = []
    for runs in by_sha.values():
        if not any(
            run["path"] == CORE_WORKFLOW and run["conclusion"] == "success" for run in runs
        ):
            continue
        if any(run["conclusion"] not in ("success", "skipped", "neutral") for run in runs):
            continue
        start = min(run["created"] for run in runs)
        end = max(run["updated"] for run in runs)
        if end <= start or end - start > 8 * 3600:
            continue
        rows.append((start, (end - start) / 60.0))
    return rows


def _window(rows: list[tuple[int, float]], start: int, end: int) -> list[float]:
    return [minutes for created, minutes in rows if start <= created < end]


def badge_for(median_minutes: float | None) -> dict:
    """Build a shields.io endpoint badge object."""
    if median_minutes is None:
        return {
            "schemaVersion": 1,
            "label": "PR CI median (7d)",
            "message": "n/a",
            "color": "lightgrey",
        }
    if median_minutes <= 45:
        color = "brightgreen"
    elif median_minutes <= 75:
        color = "green"
    elif median_minutes <= 120:
        color = "yellow"
    else:
        color = "orange"
    return {
        "schemaVersion": 1,
        "label": "PR CI median (7d)",
        "message": f"{round(median_minutes)} min",
        "color": color,
    }


def build_report(records: list[dict], now: int, window_days: int) -> dict:
    passing_rows = passing_head_rows(records)
    passing_recent = _window(passing_rows, now - 7 * DAY, now + 1)
    passing_previous = _window(passing_rows, now - 14 * DAY, now - 7 * DAY)
    passing_summary = summarize(passing_recent)
    passing_summary["previous"] = summarize(passing_previous)

    core_rows = sorted(
        (
            (record["created"], (record["updated"] - record["created"]) / 60.0)
            for record in records
            if record["path"] == CORE_WORKFLOW and record["conclusion"] == "success"
        ),
        key=lambda row: row[0],
    )
    core_recent = _window(core_rows, now - 7 * DAY, now + 1)
    core_previous = _window(core_rows, now - 14 * DAY, now - 7 * DAY)
    core_summary = summarize(core_recent)
    core_summary["previous"] = summarize(core_previous)
    core_records = [record for record in records if record["path"] == CORE_WORKFLOW]
    core_name = (
        max(core_records, key=lambda record: record["created"])["name"]
        if core_records
        else "[Core] Build, Test, and Javadoc"
    )

    recent_success: dict[str, list[tuple[int, float, str]]] = defaultdict(list)
    for record in records:
        if record["conclusion"] == "success" and record["created"] >= now - 7 * DAY:
            recent_success[record["path"]].append(
                (
                    record["created"],
                    (record["updated"] - record["created"]) / 60.0,
                    record["name"],
                )
            )
    slowest = []
    for path, entries in recent_success.items():
        if len(entries) < 3:
            continue
        summary = summarize([minutes for _created, minutes, _name in entries])
        summary["path"] = path
        summary["name"] = max(entries, key=lambda entry: entry[0])[2]
        slowest.append(summary)
    slowest.sort(key=lambda row: -(row["median_min"] or 0.0))

    return {
        "generated_at": dt.datetime.fromtimestamp(now, dt.UTC).isoformat(
            timespec="seconds"
        ),
        "window_days": window_days,
        "passing_heads": {
            "recent_7d": passing_summary,
            "weekly": weekly_series(passing_rows),
        },
        "main_workflow": {
            "path": CORE_WORKFLOW,
            "name": core_name,
            "recent_7d": core_summary,
            "weekly": weekly_series(core_rows),
        },
        "slowest_workflows_7d": slowest[:8],
        "badge": badge_for(passing_summary["median_min"]),
    }


def _minutes(value: float | None) -> str:
    if value is None:
        return "—"
    text = f"{value:.1f}".rstrip("0").rstrip(".")
    return f"{text} min"


def _md_cell(text: str) -> str:
    return str(text).replace("|", "\\|")


def render_markdown(report: dict) -> str:
    lines = ["## Pull-request CI run time", ""]
    passing = report["passing_heads"]["recent_7d"]
    passing_previous = passing.get("previous") or {}
    if passing["n"]:
        delta_text = ""
        if passing_previous.get("n") and passing.get("median_min") is not None:
            delta = passing["median_min"] - passing_previous["median_min"]
            delta_text = f" ({delta:+.1f} min)"
        lines.append(
            f"**Passing pull-request heads, last 7 days:** {_minutes(passing['median_min'])} median, "
            f"{_minutes(passing['p90_min'])} p90 across {passing['n']} heads; previous 7 days "
            f"{_minutes(passing_previous.get('median_min'))}{delta_text}."
        )
    else:
        lines.append("**Passing pull-request heads, last 7 days:** no passing heads recorded.")

    main = report["main_workflow"]["recent_7d"]
    main_previous = main.get("previous") or {}
    lines.append(
        f"**Main workflow `{report['main_workflow']['name']}`, last 7 days:** "
        f"{_minutes(main['median_min'])} median, {_minutes(main['p90_min'])} p90 across "
        f"{main['n']} runs; previous 7 days {_minutes(main_previous.get('median_min'))}."
    )

    lines.extend(
        [
            "",
            "### Weekly passing-PR pipeline wall time",
            "",
            "| Week starting | Passing heads | Median | p90 |",
            "| --- | ---: | ---: | ---: |",
        ]
    )
    for row in report["passing_heads"]["weekly"]:
        lines.append(
            f"| {row['week_start']} | {row['n']} | {_minutes(row['median_min'])} | {_minutes(row['p90_min'])} |"
        )

    lines.extend(
        [
            "",
            "### Slowest pull-request workflows, last 7 days",
            "",
            "| Workflow | Runs | Median | p90 |",
            "| --- | ---: | ---: | ---: |",
        ]
    )
    for row in report["slowest_workflows_7d"]:
        lines.append(
            f"| {_md_cell(row['name'])} | {row['n']} | {_minutes(row['median_min'])} | {_minutes(row['p90_min'])} |"
        )

    lines.extend(
        [
            "",
            (
                "Method: GitHub Actions API `pull_request` workflow runs, first attempts only; workflow "
                "wall time runs from trigger to completion and includes runner queue time. A passing "
                "head is one where every triggered workflow succeeded and the main workflow ran "
                "successfully. Times are minutes."
            ),
        ]
    )
    return "\n".join(lines) + "\n"


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo", default=os.environ.get("GITHUB_REPOSITORY", "equinor/neqsim"))
    parser.add_argument("--days", type=int, default=28, help="rolling history window")
    parser.add_argument("--json-out", type=Path, help="write the shields.io endpoint badge JSON here")
    parser.add_argument("--summary-file", type=Path, help="append the markdown summary to this file")
    parser.add_argument("--workers", type=int, default=4)
    args = parser.parse_args()

    token = os.environ.get("GITHUB_TOKEN") or os.environ.get("GH_TOKEN")
    if not token:
        print("[ci-timing] warning: no GITHUB_TOKEN; requests hit the low anonymous rate limit", file=sys.stderr)

    now = int(time.time())
    today = dt.datetime.fromtimestamp(now, dt.UTC).date()
    start_day = today - dt.timedelta(days=args.days)
    records = fetch_runs_between(args.repo, token, start_day, today, workers=args.workers)
    report = build_report(records, now, args.days)

    if args.json_out:
        args.json_out.parent.mkdir(parents=True, exist_ok=True)
        args.json_out.write_text(
            json.dumps(report["badge"], indent=2, sort_keys=True) + "\n", encoding="utf-8"
        )
    summary = render_markdown(report)
    if args.summary_file:
        args.summary_file.parent.mkdir(parents=True, exist_ok=True)
        with args.summary_file.open("a", encoding="utf-8") as handle:
            handle.write(summary)
    print(
        f"[ci-timing] {len(records)} PR runs, {report['passing_heads']['recent_7d']['n']} passing "
        f"heads in the last 7 days, badge={report['badge']['message']}"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
