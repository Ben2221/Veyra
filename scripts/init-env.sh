#!/usr/bin/env bash
# Creates .env from .env.example with random secrets. If .env exists, only adds
# variables that are missing: existing values stay, because the database volumes
# keep the passwords they were first created with.
set -euo pipefail
cd "$(dirname "$0")/.."

random_hex() { od -An -N24 -tx1 /dev/urandom | tr -d ' \n'; }
one_line_base64() { openssl base64 -A; }

signing_key="$(openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:P-256)"
signing_private_key="$(openssl pkcs8 -topk8 -nocrypt -outform DER <<< "$signing_key" | one_line_base64)"
signing_public_key="$(openssl pkey -pubout -outform DER <<< "$signing_key" | one_line_base64)"

fill_in() {
  local line="$1"
  case "$line" in
    *=__GENERATE__) printf '%s%s\n' "${line%__GENERATE__}" "$(random_hex)" ;;
    *=__GENERATE_SIGNING_PRIVATE_KEY__) printf '%s%s\n' "${line%__GENERATE*}" "$signing_private_key" ;;
    *=__GENERATE_SIGNING_PUBLIC_KEY__) printf '%s%s\n' "${line%__GENERATE*}" "$signing_public_key" ;;
    *) printf '%s\n' "$line" ;;
  esac
}

umask 077
temp_file="$(mktemp .env.XXXXXX)"
trap 'rm -f "$temp_file"' EXIT

if [[ -e .env ]]; then
  cp .env "$temp_file"
  added=0
  while IFS= read -r line || [[ -n "$line" ]]; do
    line="${line%$'\r'}"
    if [[ "$line" =~ ^([A-Z_]+)= ]] && ! grep -q "^${BASH_REMATCH[1]}=" .env; then
      fill_in "$line" >> "$temp_file"
      added=$((added + 1))
    fi
  done < .env.example
  mv "$temp_file" .env
  echo ".env already exists; added $added missing variable(s)."
else
  while IFS= read -r line || [[ -n "$line" ]]; do
    fill_in "${line%$'\r'}" >> "$temp_file"
  done < .env.example
  mv "$temp_file" .env
  echo "Created .env with generated secrets."
fi
