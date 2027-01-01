#!/bin/bash
# Cross-platform Spotless runner.
#
# Usage: run_spotless.sh <apply|check> [all|root|mcp] [file ...]
#
# The project defaults to "all" (root reactor and MCP server). When files are
# given, only those files are formatted or checked, which keeps git hooks fast.

set -euo pipefail

goal="${1:?usage: run_spotless.sh <apply|check> [all|root|mcp] [file ...]}"
project="${2:-all}"
shift $(($# < 2 ? $# : 2))

if [[ "$OSTYPE" == "msys" || "$OSTYPE" == "win32" || "$OSTYPE" == "cygwin" ]]; then
  mvnw=./mvnw.cmd
else
  mvnw=./mvnw
fi

# Above this many files, scanning the module is as fast as a long file list.
max_files=200
files_arg=()
if (($# > 0 && $# <= max_files)); then
  patterns=()
  for file in "$@"; do
    # Spotless matches these regexes against absolute paths; "." also matches
    # the Windows path separator.
    escaped=$(printf '%s' "$file" | sed -e 's/[][\.^$*+?(){}|]/\\&/g' -e 's#/#.#g')
    patterns+=(".*${escaped}")
  done
  files_arg=("-DspotlessFiles=$(IFS=,; echo "${patterns[*]}")")
fi

run_root() {
  "$mvnw" -q -pl :neqsim-process "${files_arg[@]+"${files_arg[@]}"}" "spotless:$goal"
}

run_mcp() {
  "$mvnw" -q -f neqsim-mcp-server/pom.xml "${files_arg[@]+"${files_arg[@]}"}" "spotless:$goal"
}

case "$project" in
  root) run_root ;;
  mcp) run_mcp ;;
  all) run_root && run_mcp ;;
  *)
    echo "Unknown project '$project' (expected all, root or mcp)" >&2
    exit 2
    ;;
esac
