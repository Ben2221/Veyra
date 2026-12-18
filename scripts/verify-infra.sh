#!/usr/bin/env bash
# Verifies the running development stack by behaviour, not just by container
# status. Usage: docker compose up -d --build && scripts/verify-infra.sh
set -uo pipefail
cd "$(dirname "$0")/.." || exit 2

[[ -f .env ]] || { echo "Missing .env; run scripts/init-env.sh first." >&2; exit 2; }
command -v docker > /dev/null || { echo "docker is not on PATH." >&2; exit 2; }
set -a; source ./.env; set +a

failures=0
pass() { printf '  ok    %s\n' "$1"; }
fail() { printf '  FAIL  %s\n' "$1"; failures=$((failures + 1)); }
check() {
  local label="$1"; shift
  if "$@" > /dev/null 2>&1; then pass "$label"; else fail "$label"; fi
}

# retry <seconds> <command...>
retry() {
  local deadline=$((SECONDS + $1)); shift
  until "$@"; do
    (( SECONDS >= deadline )) && return 1
    sleep 3
  done
}

container_field() {
  local id
  id="$(docker compose ps -aq "$1")" && [[ -n "$id" ]] || return 1
  docker inspect -f "$2" "$id"
}
is_healthy() { [[ "$(container_field "$1" '{{.State.Health.Status}}')" == healthy ]]; }
has_completed() { [[ "$(container_field "$1" '{{.State.Status}} {{.State.ExitCode}}')" == "exited 0" ]]; }
http_ok() { curl -fsS -m 5 -o /dev/null "$1"; }

echo "Containers"
for service in postgres redis-cache redis-cart kafka prometheus grafana kafka-ui mailpit \
  identity-service catalog-service cart-service inventory-service order-service \
  payment-simulator payment-service fulfillment-service notification-service analytics-service \
  api-gateway frontend; do
  check "$service is healthy" retry 180 is_healthy "$service"
done
check "kafka-init completed" retry 120 has_completed kafka-init
check "tempo is ready" retry 90 http_ok "http://localhost:${TEMPO_HOST_PORT}/ready"

echo "Frontend"
web="http://localhost:${WEB_HOST_PORT:-8000}"
headers="$(curl -fsS -m 5 -D - -o /dev/null "$web/")"
page_ok() { curl -fsS -m 5 "$1" | grep -q 'id="root"'; }
check "serves the application" page_ok "$web/"
check "serves client-side routes" page_ok "$web/admin/orders"
[[ "$(curl -s -m 5 -o /dev/null -w '%{http_code}' "$web/assets/missing.js")" == 404 ]] \
  && pass "a missing asset is not the page" || fail "a missing asset is not the page"
grep -qi "^content-security-policy: .*connect-src 'self' http://localhost:${PAYMENT_SIMULATOR_HOST_PORT}" <<< "$headers" \
  && pass "sends a Content-Security-Policy" || fail "sends a Content-Security-Policy"
grep -qi '^server: nginx\s*$' <<< "$headers" \
  && pass "hides the Nginx version" || fail "hides the Nginx version"
api_ok() { curl -fsS -m 10 "$web/api/v1/products?size=1" | grep -q '"items"'; }
check "forwards /api to the gateway" retry 60 api_ok

echo "PostgreSQL isolation"
# Connects to the service name, not 127.0.0.1: the image trusts loopback
# connections, which would hide a wrong password.
psql_as() {
  docker compose exec -T -e PGPASSWORD="$2" postgres \
    psql -h postgres -U "veyra_$1" -d "veyra_$3" -tAc 'select 1' < /dev/null 2>&1
}
services=(identity catalog inventory order payment fulfillment notification analytics)
for i in "${!services[@]}"; do
  service="${services[$i]}"
  other="${services[$(((i + 1) % ${#services[@]}))]}"
  password_var="${service^^}_DB_PASSWORD"
  password="${!password_var}"

  [[ "$(psql_as "$service" "$password" "$service")" == 1 ]] \
    && pass "$service role opens its own database" || fail "$service role opens its own database"
  [[ "$(psql_as "$service" "$password" "$other")" == *"permission denied for database"* ]] \
    && pass "$service role is refused by $other" || fail "$service role is refused by $other"
done

echo "Redis policies"
redis_policy() {
  docker compose exec -T "$1" sh -c \
    'REDISCLI_AUTH="$REDIS_PASSWORD" redis-cli config get maxmemory-policy' < /dev/null | tr -d '\r' | tail -1
}
[[ "$(redis_policy redis-cache)" == allkeys-lru ]] \
  && pass "redis-cache evicts" || fail "redis-cache evicts"
[[ "$(redis_policy redis-cart)" == noeviction ]] \
  && pass "redis-cart never evicts" || fail "redis-cart never evicts"

echo "Kafka"
kafka_cli() {
  docker compose exec -T -e KAFKA_HEAP_OPTS=-Xmx128m kafka \
    "/opt/kafka/bin/$1" --bootstrap-server localhost:9092 "${@:2}"
}
existing_topics="$(kafka_cli kafka-topics.sh --describe < /dev/null 2> /dev/null | tr '\t' ' ')"
while read -r name partitions _ <&3; do
  [[ -z "$name" || "$name" == \#* ]] && continue
  if grep -Eq "Topic: ${name//./\\.} .*PartitionCount: ${partitions} " <<< "$existing_topics"; then
    pass "$name has $partitions partition(s)"
  else
    fail "$name has $partitions partition(s)"
  fi
done 3< infra/kafka/topics.txt

smoke_topic="veyra.infra.smoke.$$"
kafka_cli kafka-topics.sh --create --topic "$smoke_topic" --partitions 1 --replication-factor 1 < /dev/null > /dev/null 2>&1
echo "ping-$$" | kafka_cli kafka-console-producer.sh --topic "$smoke_topic" > /dev/null 2>&1
received="$(kafka_cli kafka-console-consumer.sh --topic "$smoke_topic" --from-beginning \
  --max-messages 1 --timeout-ms 20000 < /dev/null 2> /dev/null | tr -d '\r')"
[[ "$received" == "ping-$$" ]] && pass "message round trip" || fail "message round trip"
kafka_cli kafka-topics.sh --delete --topic "$smoke_topic" < /dev/null > /dev/null 2>&1

echo "Observability"
all_targets_up() {
  local result
  result="$(curl -fsS -m 5 -G "http://localhost:${PROMETHEUS_HOST_PORT}/api/v1/query" \
    --data-urlencode 'query=count(up == 1)')" && [[ "$result" == *'"13"'* ]]
}
check "Prometheus scrapes all 13 targets" retry 60 all_targets_up
for uid in prometheus tempo; do
  # Credentials go through stdin so that they do not appear in the process list.
  datasource_ok() {
    curl -fsS -m 10 -o /dev/null -K - "http://localhost:${GRAFANA_HOST_PORT}/api/datasources/uid/$1/health" \
      <<< "user = \"admin:${GRAFANA_ADMIN_PASSWORD}\""
  }
  check "Grafana reaches $uid" retry 60 datasource_ok "$uid"
done

echo
if (( failures > 0 )); then
  echo "$failures check(s) failed. Inspect with: docker compose ps -a; docker compose logs <service>"
  exit 1
fi
echo "All infrastructure checks passed."
