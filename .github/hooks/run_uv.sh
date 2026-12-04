#!/usr/bin/env bash
# GUI Git clients may not inherit the user's interactive-shell PATH.

if command -v uv >/dev/null 2>&1; then
  exec uv "$@"
fi

for candidate in "$HOME/.local/bin/uv" "$HOME/.local/bin/uv.exe" \
                 "$HOME/.cargo/bin/uv" "$HOME/.cargo/bin/uv.exe"; do
  if [ -x "$candidate" ]; then
    exec "$candidate" "$@"
  fi
done

if [[ "$OSTYPE" == darwin* ]]; then
  for candidate in /opt/homebrew/bin/uv /usr/local/bin/uv; do
    if [ -x "$candidate" ]; then
      exec "$candidate" "$@"
    fi
  done
fi

printf '%s\n' \
  'uv was not found on PATH or in standard installation locations.' \
  'Install uv (https://docs.astral.sh/uv/getting-started/installation/), or add its directory to the PATH inherited by your Git client and restart that client.' >&2
exit 127
