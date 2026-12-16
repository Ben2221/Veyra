#!/usr/bin/env bash
# Creates .env from .env.example with random secrets. Refuses to overwrite,
# because existing volumes keep the passwords they were first created with.
set -euo pipefail
cd "$(dirname "$0")/.."

if [[ -e .env ]]; then
  echo ".env already exists; leaving it unchanged." >&2
  exit 0
fi

random_hex() { od -An -N24 -tx1 /dev/urandom | tr -d ' \n'; }

umask 077
temp_file="$(mktemp .env.XXXXXX)"
trap 'rm -f "$temp_file"' EXIT

while IFS= read -r line || [[ -n "$line" ]]; do
  line="${line%$'\r'}"
  if [[ "$line" == *=__GENERATE__ ]]; then
    line="${line%__GENERATE__}$(random_hex)"
  fi
  printf '%s\n' "$line"
done < .env.example > "$temp_file"

mv "$temp_file" .env
echo "Created .env with generated secrets."
