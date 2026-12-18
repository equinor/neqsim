"""Promote a fork PR without losing its Markdown description."""

import argparse
import json
import os
import subprocess


def gh(*args):
    """Run an authenticated GitHub CLI command without a visible child window."""
    return subprocess.run(
        ["gh", *args],
        check=True,
        capture_output=True,
        text=True,
        encoding="utf-8",
        env={**os.environ, "GH_PROMPT_DISABLED": "1"},
        creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0),
    ).stdout


def main():
    """Preview or apply a promotion, preserving existing upstream notes."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("number", type=int)
    parser.add_argument("--fork", default="EvenSol/neqsim")
    parser.add_argument("--upstream", default="equinor/neqsim")
    parser.add_argument("--base", default="master")
    parser.add_argument("--apply", action="store_true")
    args = parser.parse_args()
    source = json.loads(gh("api", f"repos/{args.fork}/pulls/{args.number}"))
    head = source["head"]
    owner = head["repo"]["owner"]["login"]
    ref = head["ref"]
    label = f"{owner}:{ref}"
    original = source["body"] or ""
    provenance = f"Source PR: {source['html_url']}"
    matches = json.loads(
        gh("api", "--method", "GET", f"repos/{args.upstream}/pulls",
           "-f", "state=open", "-f", f"head={label}", "-f", f"base={args.base}")
    )
    matches = [
        pr for pr in matches
        if pr["head"]["repo"]["full_name"].lower()
        == head["repo"]["full_name"].lower()
    ]
    if len(matches) > 1:
        raise SystemExit("Ambiguous upstream PR match")
    existing = matches[0] if matches else None
    body = (existing["body"] or "") if existing else ""
    if original not in body:
        body = body + "\n\n" + original if body else original
    if provenance not in body:
        body = body + "\n\n" + provenance
    print(f"{'Repair' if existing else 'Create'}: {args.upstream} {label}")
    print(source["title"])
    print(body)
    if not args.apply:
        return
    if existing:
        number = existing["number"]
        if body != (existing["body"] or ""):
            gh("api", "--method", "PATCH",
               f"repos/{args.upstream}/pulls/{number}", "-f", f"body={body}")
    else:
        created = json.loads(gh(
            "api", "--method", "POST", f"repos/{args.upstream}/pulls",
            "-f", f"title={source['title']}", "-f", f"head={label}",
            "-f", f"base={args.base}", "-f", f"body={body}", "-F", "draft=true"
        ))
        number = created["number"]
    result = json.loads(gh("api", f"repos/{args.upstream}/pulls/{number}"))
    if (result["body"] or "") != body:
        raise SystemExit("Verification failed: upstream body differs")
    print(f"Verified: {result['html_url']}")


if __name__ == "__main__":
    main()
