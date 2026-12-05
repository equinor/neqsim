#!/usr/bin/env python3
"""Determine whether a Git diff changes executable Java source."""

import argparse
import subprocess
import sys
from typing import List


def _append_space_if_needed(output: List[str]) -> None:
    """Keep adjacent Java tokens separate after removing a comment."""
    if output and output[-1] not in " \t\f\r\n":
        output.append(" ")


def remove_java_comments(source: str) -> str:
    """Return Java source with comments removed and code whitespace normalized."""
    output = []
    index = 0
    state = "code"
    quote = ""

    while index < len(source):
        character = source[index]

        if state == "line_comment":
            if character == "\n":
                _append_space_if_needed(output)
                state = "code"
            index += 1
            continue

        if state == "block_comment":
            if source.startswith("*/", index):
                _append_space_if_needed(output)
                state = "code"
                index += 2
            else:
                index += 1
            continue

        if state == "text_block":
            if source.startswith('"""', index):
                output.extend('"""')
                index += 3
                state = "code"
            else:
                output.append(character)
                index += 1
            continue

        if state in ("string", "character"):
            output.append(character)
            if character == "\\" and index + 1 < len(source):
                output.append(source[index + 1])
                index += 2
                continue
            if character == quote:
                state = "code"
            index += 1
            continue

        if source.startswith("//", index):
            _append_space_if_needed(output)
            state = "line_comment"
            index += 2
        elif source.startswith("/*", index):
            _append_space_if_needed(output)
            state = "block_comment"
            index += 2
        elif source.startswith('"""', index):
            output.extend('"""')
            state = "text_block"
            index += 3
        elif character == '"':
            output.append(character)
            quote = character
            state = "string"
            index += 1
        elif character == "'":
            output.append(character)
            quote = character
            state = "character"
            index += 1
        elif character in " \t\f\r\n":
            _append_space_if_needed(output)
            index += 1
        else:
            output.append(character)
            index += 1

    if state not in ("code", "line_comment"):
        raise ValueError("Unterminated Java comment or literal")
    return "".join(output).strip(" \t\f\r\n")


def _git_output(arguments: List[str]) -> str:
    """Run Git and return its UTF-8 output."""
    return subprocess.check_output(arguments, text=True, encoding="utf-8")


def java_code_changed(base: str, head: str) -> bool:
    """Compare changed Java files after removing comments."""
    _git_output(["git", "cat-file", "-e", "{}^{{commit}}".format(base)])
    _git_output(["git", "cat-file", "-e", "{}^{{commit}}".format(head)])
    paths = _git_output(
        ["git", "diff", "--no-renames", "--name-only", "-z", base, head, "--", "*.java"]
    ).split("\0")

    for path in paths:
        if not path:
            continue
        try:
            before = _git_output(["git", "show", "{}:{}".format(base, path)])
            after = _git_output(["git", "show", "{}:{}".format(head, path)])
        except subprocess.CalledProcessError:
            # Added/deleted files or an unreadable blob must run the tests.
            return True
        # Java translates Unicode escapes before tokenization, including in
        # comments. Text blocks are outside the Java 8 source contract.
        if any("\\u" in source or '"""' in source for source in (before, after)):
            return True
        if remove_java_comments(before) != remove_java_comments(after):
            return True
    return False


def main() -> int:
    """Print whether a diff contains Java code changes."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", required=True, help="Base Git commit")
    parser.add_argument("--head", required=True, help="Head Git commit")
    args = parser.parse_args()
    try:
        print("true" if java_code_changed(args.base, args.head) else "false")
    except (subprocess.CalledProcessError, ValueError) as error:
        print(
            "Could not compare Java source commits: {}".format(error), file=sys.stderr
        )
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
