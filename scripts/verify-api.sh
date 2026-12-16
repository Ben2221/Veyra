#!/usr/bin/env bash
# Tests the running application through the gateway, as a client would.
# Usage: docker compose up -d --build && scripts/verify-api.sh
set -uo pipefail
cd "$(dirname "$0")/.." || exit 2

[[ -f .env ]] || { echo "Missing .env; run scripts/init-env.sh first." >&2; exit 2; }
set -a; source ./.env; set +a

base="http://localhost:${GATEWAY_HOST_PORT}/api/v1"
body_file="$(mktemp)"; cookies="$(mktemp)"
trap 'rm -f "$body_file" "$cookies"' EXIT
failures=0

# request <label> <expected status> <text expected in the body> <curl arguments...>
request() {
  local label="$1" expected="$2" text="$3" status; shift 3
  status="$(curl -sS -m 15 -o "$body_file" -w '%{http_code}' "$@")"
  if [[ "$status" == "$expected" ]] && { [[ -z "$text" ]] || grep -qF -- "$text" "$body_file"; }; then
    printf '  ok    %s\n' "$label"
  else
    printf '  FAIL  %s: expected %s, got %s: %s\n' "$label" "$expected" "$status" "$(head -c 300 "$body_file")"
    failures=$((failures + 1))
  fi
}
json=(-H 'Content-Type: application/json')
access_token() { sed -n 's/.*"accessToken":"\([^"]*\)".*/\1/p' "$body_file"; }

echo "Gateway"
deadline=$((SECONDS + 180))
until curl -fsS -m 5 -o /dev/null "$base/products" 2> /dev/null || (( SECONDS >= deadline )); do sleep 3; done

echo "Identity"
email="customer-$(date +%s)@example.com"
password="a-long-passphrase-$RANDOM"
request "register a customer" 201 '"CUSTOMER"' "${json[@]}" \
  -d "{\"email\":\"$email\",\"password\":\"$password\",\"fullName\":\"Sample Customer\"}" "$base/auth/register"
request "refuse a wrong password" 401 INVALID_CREDENTIALS "${json[@]}" \
  -d "{\"email\":\"$email\",\"password\":\"wrong-passphrase\"}" "$base/auth/login"
request "log in" 200 accessToken "${json[@]}" -c "$cookies" \
  -d "{\"email\":\"$email\",\"password\":\"$password\"}" "$base/auth/login"
customer_token="$(access_token)"
request "read the account" 200 "$email" -H "Authorization: Bearer $customer_token" "$base/account"
request "refuse a request without a token" 401 UNAUTHENTICATED "$base/account"
# The cookie is Secure, so curl would not send it over plain HTTP by itself.
refresh_token="$(awk '$6 == "veyra_refresh" { print $7 }' "$cookies")"
request "refresh the session" 200 accessToken -X POST -H "Cookie: veyra_refresh=$refresh_token" "$base/auth/refresh"

echo "Catalog"
request "list products" 200 '"totalItems":' "$base/products?sort=price,asc"
request "search products" 200 'Stoneware Mug' "$base/products/search?q=mug"
request "read a product" 200 'MUG-STONE-BLACK' "$base/products/0197a1c0-0000-7000-8000-00000000a001"
request "refuse an unknown sort field" 400 INVALID_SORT "$base/products?sort=secret"

echo "Administration"
category="{\"name\":\"Check\",\"slug\":\"check-$(date +%s)\"}"
request "refuse a customer" 403 FORBIDDEN -H "Authorization: Bearer $customer_token" "${json[@]}" \
  -d "$category" "$base/admin/categories"
request "log in as administrator" 200 accessToken "${json[@]}" \
  -d "{\"email\":\"$IDENTITY_ADMIN_EMAIL\",\"password\":\"$IDENTITY_ADMIN_PASSWORD\"}" "$base/auth/login"
admin_token="$(access_token)"
request "create a category" 201 '"Check"' -H "Authorization: Bearer $admin_token" "${json[@]}" \
  -d "$category" "$base/admin/categories"
category_id="$(sed -n 's/.*"id":"\([^"]*\)".*/\1/p' "$body_file")"
request "delete the category" 204 "" -X DELETE -H "Authorization: Bearer $admin_token" \
  "$base/admin/categories/$category_id"

echo "Tracing"
trace_found=false
deadline=$((SECONDS + 60))
until $trace_found || (( SECONDS >= deadline )); do
  if curl -fsS -m 10 -G "http://localhost:${TEMPO_HOST_PORT}/api/search" --data-urlencode \
      'q={ resource.service.name = "api-gateway" } >> { resource.service.name = "catalog-service" }' \
      | grep -q '"traceID"'; then
    trace_found=true
  else
    sleep 3
  fi
done
if $trace_found; then
  echo "  ok    one trace covers the gateway and the catalogue"
else
  echo "  FAIL  one trace covers the gateway and the catalogue"; failures=$((failures + 1))
fi

echo
if (( failures > 0 )); then
  echo "$failures check(s) failed. Inspect with: docker compose logs api-gateway identity-service catalog-service"
  exit 1
fi
echo "All API checks passed."
