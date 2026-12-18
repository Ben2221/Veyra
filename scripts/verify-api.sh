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

echo "Cart"
customer=(-H "Authorization: Bearer $customer_token")
request "start with an empty cart" 200 '"items":[]' "${customer[@]}" "$base/cart"
request "add an item at the catalogue price" 200 '"subtotal":{"amountMinor":3600' "${customer[@]}" "${json[@]}" \
  -d '{"sku":"MUG-STONE-BLACK","quantity":2}' "$base/cart/items"
request "refuse an unknown product" 404 NOT_FOUND "${customer[@]}" "${json[@]}" \
  -d '{"sku":"NO-SUCH-SKU","quantity":1}' "$base/cart/items"
request "change the quantity" 200 '"subtotal":{"amountMinor":1800' "${customer[@]}" "${json[@]}" \
  -X PUT -d '{"quantity":1}' "$base/cart/items/MUG-STONE-BLACK"
request "remove the item" 204 "" "${customer[@]}" -X DELETE "$base/cart/items/MUG-STONE-BLACK"

echo "Inventory"
admin=(-H "Authorization: Bearer $admin_token")
east=0197a1c0-0000-7000-8000-00000000e001
west=0197a1c0-0000-7000-8000-00000000e002
new_uuid() { printf '%08x-%04x-4%03x-8000-%012x' "$(date +%s)" "$RANDOM" "$((RANDOM % 4096))" "$RANDOM$RANDOM"; }
request "refuse stock figures to a customer" 403 FORBIDDEN "${customer[@]}" "$base/inventory/BOTTLE-500"
request "read the stock of a SKU" 200 '"available":' "${admin[@]}" "$base/inventory/BOTTLE-500"
# A SKU of its own, so that repeated runs do not change the sample data.
sku="CHECK-$(date +%s)"
key="$(new_uuid)"
for attempt in "receive 10 units" "repeat the request without counting twice"; do
  request "$attempt" 200 '"onHand":10' "${admin[@]}" "${json[@]}" -H "Idempotency-Key: $key" \
    -d "{\"warehouseId\":\"$east\",\"sku\":\"$sku\",\"quantityDelta\":10,\"reason\":\"RECEIVED\"}" \
    "$base/admin/inventory/adjustments"
done
transfer="$(new_uuid)"
request "refuse to transfer more than there is" 409 INSUFFICIENT_STOCK "${admin[@]}" "${json[@]}" \
  -H "Idempotency-Key: $(new_uuid)" "$base/admin/inventory/transfers" \
  -d "{\"sourceWarehouseId\":\"$east\",\"targetWarehouseId\":\"$west\",\"sku\":\"$sku\",\"quantity\":11}"
request "dispatch a transfer" 201 IN_TRANSIT "${admin[@]}" "${json[@]}" \
  -H "Idempotency-Key: $transfer" "$base/admin/inventory/transfers" \
  -d "{\"sourceWarehouseId\":\"$east\",\"targetWarehouseId\":\"$west\",\"sku\":\"$sku\",\"quantity\":4}"
request "exclude units in transit" 200 '"onHand":6' "${admin[@]}" "$base/inventory/$sku"
request "receive the transfer" 200 RECEIVED "${admin[@]}" -X POST "$base/admin/inventory/transfers/$transfer/receive"
request "count received units again" 200 '"onHand":10' "${admin[@]}" "$base/inventory/$sku"

echo "Orders"
# eventually <label> <text expected in the body> <curl arguments...>: messages take a moment to arrive
eventually() {
  local label="$1" text="$2" deadline=$((SECONDS + 90)); shift 2
  until curl -sS -m 15 -o "$body_file" "$@" && grep -qF -- "$text" "$body_file"; do
    if (( SECONDS >= deadline )); then
      printf '  FAIL  %s: %s\n' "$label" "$(head -c 300 "$body_file")"
      failures=$((failures + 1))
      return
    fi
    sleep 1
  done
  printf '  ok    %s\n' "$label"
}
order_id() { sed -n 's/^{"id":"\([^"]*\)".*/\1/p' "$body_file"; }
checkout() {
  printf '{"expectedTotal":{"amountMinor":%s,"currency":"USD"},"contactEmail":"%s","shippingAddress":%s}' \
    "$1" "$email" '{"recipient":"Sample Customer","line1":"1 Example Street","city":"Springfield","postalCode":"12345","countryCode":"US"}'
}
place_order() {
  request "$1" 201 '"status":"PENDING"' "${customer[@]}" "${json[@]}" -H "Idempotency-Key: $2" \
    -d "$(checkout "$3")" "$base/orders"
}
set_mugs() {
  request "put $1 mugs into the cart" 200 "\"quantity\":$1" "${customer[@]}" "${json[@]}" \
    -X PUT -d "{\"quantity\":$1}" "$base/cart/items/MUG-STONE-BLACK"
}

eventually "show stock in the catalogue" '"inStock":true' "$base/products/search?q=mug"
request "refuse an empty cart" 409 CART_EMPTY "${customer[@]}" "${json[@]}" -H "Idempotency-Key: $(new_uuid)" \
  -d "$(checkout 3600)" "$base/orders"
request "fill the cart" 200 '"subtotal":{"amountMinor":3600' "${customer[@]}" "${json[@]}" \
  -d '{"sku":"MUG-STONE-BLACK","quantity":2}' "$base/cart/items"
request "refuse a total the customer did not see" 409 PRICE_CHANGED "${customer[@]}" "${json[@]}" \
  -H "Idempotency-Key: $(new_uuid)" -d "$(checkout 1)" "$base/orders"

order_key="$(new_uuid)"
place_order "place an order" "$order_key" 3600
order="$(order_id)"
request "return the same order for a repeated request" 201 "\"id\":\"$order\"" "${customer[@]}" "${json[@]}" \
  -H "Idempotency-Key: $order_key" -d "$(checkout 3600)" "$base/orders"
eventually "reserve its stock and prepare its payment" '"status":"PAYMENT_PENDING"' "${customer[@]}" "$base/orders/$order"
request "keep the cart until the order is confirmed" 200 MUG-STONE-BLACK "${customer[@]}" "$base/cart"
request "refuse the order to another user" 403 FORBIDDEN "${admin[@]}" "$base/orders/$order"
request "show the order to an administrator" 200 '"sagaStep":"AWAITING_PAYMENT"' "${admin[@]}" "$base/admin/orders/$order"
request "cancel the order" 202 "" "${customer[@]}" -X POST "$base/orders/$order/cancel"
eventually "close its payment and release its stock" '"status":"CANCELLED"' "${customer[@]}" "$base/orders/$order"

# More than any warehouse holds, but within the limit of the cart.
request "put a scarce product into the cart" 200 LAMP-TASK "${customer[@]}" "${json[@]}" \
  -d '{"sku":"LAMP-TASK","quantity":99}' "$base/cart/items"
total="$(sed -n 's/.*"subtotal":{"amountMinor":\([0-9]*\).*/\1/p' "$body_file")"
place_order "accept an order that cannot be filled" "$(new_uuid)" "$total"
order="$(order_id)"
eventually "fail it" '"reason":"INVENTORY_UNAVAILABLE"' "${customer[@]}" "$base/orders/$order"
request "remove the scarce product" 204 "" "${customer[@]}" -X DELETE "$base/cart/items/LAMP-TASK"

set_mugs 1
docker compose stop inventory-service > /dev/null 2>&1
place_order "accept an order while Inventory is down" "$(new_uuid)" 1800
order="$(order_id)"
sleep 5
request "leave it pending" 200 '"status":"PENDING"' "${customer[@]}" "$base/orders/$order"
docker compose start inventory-service > /dev/null 2>&1
eventually "continue once Inventory is back" '"status":"PAYMENT_PENDING"' "${customer[@]}" "$base/orders/$order"
request "cancel it" 202 "" "${customer[@]}" -X POST "$base/orders/$order/cancel"
eventually "complete the cancellation" '"status":"CANCELLED"' "${customer[@]}" "$base/orders/$order"

echo "Payments"
# pay <order> <scenario>: what the browser does. Prints the status of the provider's answer.
pay() {
  local secret url
  curl -sS -m 15 -o "$body_file" "${customer[@]}" "${json[@]}" -d "{\"orderId\":\"$1\"}" "$base/payments"
  secret="$(sed -n 's/.*"clientSecret":"\([^"]*\)".*/\1/p' "$body_file")"
  url="$(sed -n 's/.*"checkoutUrl":"\([^"]*\)".*/\1/p' "$body_file")"
  curl -sS -m 15 -o /dev/null -w '%{http_code}' "${json[@]}" \
    -d "{\"clientSecret\":\"$secret\",\"scenario\":\"$2\"}" "$url"
}
# pays <label> <order> <scenario> <expected status>
pays() {
  local status
  status="$(pay "$2" "$3")"
  if [[ "$status" == "$4" ]]; then
    printf '  ok    %s\n' "$1"
  else
    printf '  FAIL  %s: expected %s, got %s\n' "$1" "$4" "$status"
    failures=$((failures + 1))
  fi
}
payable_order() {
  place_order "place an order" "$(new_uuid)" 1800
  order="$(order_id)"
  eventually "prepare its payment" '"status":"PAYMENT_PENDING"' "${customer[@]}" "$base/orders/$order"
}

payable_order
request "refuse the payment to another user" 403 FORBIDDEN "${admin[@]}" "${json[@]}" \
  -d "{\"orderId\":\"$order\"}" "$base/payments"
request "refuse a forged webhook" 400 INVALID_SIGNATURE "${json[@]}" -d '{}' \
  -H "Simulator-Signature: t=$(date +%s),v1=$(printf '%064d' 0)" "$base/payments/webhooks"
pays "decline a card" "$order" DECLINE 402
pays "accept another card" "$order" APPROVE_WITH_REPEATED_WEBHOOK 200
eventually "confirm the order" '"status":"CONFIRMED"' "${customer[@]}" "$base/orders/$order"
eventually "empty the cart" '"items":[]' "${customer[@]}" "$base/cart"
request "find its payment" 200 '"paymentId":"' "${admin[@]}" "$base/admin/orders/$order"
payment="$(sed -n 's/.*"paymentId":"\([^"]*\)".*/\1/p' "$body_file")"
request "refuse a refund before delivery" 409 INVALID_ORDER_STATE "${admin[@]}" -X POST "$base/payments/$payment/refund"
request "cancel the paid order" 202 '"status":"CANCELLATION_PENDING"' "${customer[@]}" -X POST "$base/orders/$order/cancel"
eventually "refund it" '"status":"REFUNDED"' "${customer[@]}" "$base/orders/$order"

request "fill the cart again" 200 '"subtotal":{"amountMinor":1800' "${customer[@]}" "${json[@]}" \
  -d '{"sku":"MUG-STONE-BLACK","quantity":1}' "$base/cart/items"
payable_order
docker compose pause payment-simulator > /dev/null 2>&1
request "cancel an order while the provider does not answer" 202 "" "${customer[@]}" -X POST "$base/orders/$order/cancel"
sleep 8
request "decide nothing" 200 '"status":"CANCELLATION_PENDING"' "${customer[@]}" "$base/orders/$order"
docker compose unpause payment-simulator > /dev/null 2>&1
eventually "cancel it once the provider answers" '"status":"CANCELLED"' "${customer[@]}" "$base/orders/$order"

payable_order
pays "pay without a webhook" "$order" APPROVE_WITHOUT_WEBHOOK 200
eventually "find out by asking the provider" '"status":"CONFIRMED"' "${customer[@]}" "$base/orders/$order"

echo "Fulfillment"
eventually "assign the order to a warehouse" '"status":"ASSIGNED"' "${admin[@]}" "$base/fulfillment/orders?orderId=$order"
parcel="$(sed -n 's/.*"items":\[{"id":"\([^"]*\)".*/\1/p' "$body_file")"
step() {
  request "$1" "$2" "$3" "${admin[@]}" "${json[@]}" -X POST -d "$shipment" "$base/fulfillment/orders/$parcel/$4"
}
shipment="{\"carrier\":\"Sample Carrier\",\"trackingNumber\":\"CHECK-$(date +%s)\"}"
request "refuse warehouse work to a customer" 403 FORBIDDEN "${customer[@]}" "$base/fulfillment/orders"
step "refuse to pack what was not picked" 409 INVALID_FULFILLMENT_STATE pack
step "pick it" 200 '"status":"PICKING"' pick
eventually "tell the customer that work has begun" '"status":"PROCESSING"' "${customer[@]}" "$base/orders/$order"
step "pack it" 200 '"status":"PACKED"' pack
step "hand it to the carrier" 200 '"status":"SHIPPED"' ship
eventually "show the tracking number" '"trackingNumber":"CHECK-' "${customer[@]}" "$base/orders/$order"
request "refuse to cancel a shipped order" 409 INVALID_ORDER_STATE "${customer[@]}" -X POST "$base/orders/$order/cancel"
step "confirm the delivery" 200 '"status":"DELIVERED"' deliver
eventually "complete the order" '"status":"DELIVERED"' "${customer[@]}" "$base/orders/$order"

# Inactive, so that it never takes part in real orders.
request "open a warehouse" 201 '"code":"CHECK-' "${admin[@]}" "${json[@]}" "$base/admin/warehouses" -d "{
  \"code\":\"CHECK-$(date +%s)\",\"name\":\"Check\",\"active\":false,\"priority\":1000,\"dailyCapacity\":10,
  \"address\":{\"line1\":\"3 Example Street\",\"city\":\"Springfield\",\"postalCode\":\"12345\",\"countryCode\":\"US\"}}"
warehouse="$(sed -n 's/^{"id":"\([^"]*\)".*/\1/p' "$body_file")"
eventually "store goods in it" '"onHand":5' "${admin[@]}" "${json[@]}" -H "Idempotency-Key: $(new_uuid)" \
  -d "{\"warehouseId\":\"$warehouse\",\"sku\":\"$sku\",\"quantityDelta\":5,\"reason\":\"RECEIVED\"}" \
  "$base/admin/inventory/adjustments"

echo "Notifications"
for subject in "We received your payment" "Your order is confirmed" "Your order is on its way" \
  "Your order was delivered" "Your order is cancelled" "We returned your payment" "We could not fulfil your order"; do
  eventually "send \"$subject\"" "\"Subject\":\"$subject" -G --data-urlencode "query=to:\"$email\"" \
    "http://localhost:${MAILPIT_UI_HOST_PORT}/api/v1/search"
done
request "list what was sent" 200 '"type":"ORDER_SHIPPED","status":"SENT"' "${admin[@]}" \
  "$base/admin/notifications?orderId=$order"

echo "Analytics"
eventually "report revenue" '"grossMinor":' "${admin[@]}" "$base/admin/analytics/revenue"
eventually "report how orders end" '"INVENTORY_UNAVAILABLE":' "${admin[@]}" "$base/admin/analytics/orders"
eventually "report product performance" '"productId":"0197a1c0-0000-7000-8000-00000000a001"' "${admin[@]}" \
  "$base/admin/analytics/products"
eventually "report what was missing" '"shortages":[{"sku":"LAMP-TASK"' "${admin[@]}" "$base/admin/analytics/inventory"
eventually "report how fast warehouses work" '"medianHoursInTransit":0' "${admin[@]}" "$base/admin/analytics/fulfillment"
request "refuse reports to a customer" 403 FORBIDDEN "${customer[@]}" "$base/admin/analytics/revenue"

echo "Returns"
request "find the payment of the delivered order" 200 '"paymentId":"' "${admin[@]}" "$base/admin/orders/$order"
payment="$(sed -n 's/.*"paymentId":"\([^"]*\)".*/\1/p' "$body_file")"
request "refund it" 202 "" "${admin[@]}" -X POST "$base/payments/$payment/refund"
eventually "complete the refund" '"status":"REFUNDED"' "${customer[@]}" "$base/orders/$order"

echo "Operators"
for service in catalog cart inventory order payment fulfillment notification analytics; do
  request "find no dead letters in $service" 200 '[]' "${admin[@]}" "$base/admin/dead-letters/$service"
done
request "refuse them to a customer" 403 FORBIDDEN "${customer[@]}" "$base/admin/dead-letters/cart"
request "refuse to retry a finished order" 409 NOTHING_TO_RETRY "${admin[@]}" -X POST "$base/admin/orders/$order/retry"

echo "Tracing"
# trace <label> <services, outermost first>
trace() {
  local label="$1" query="" service deadline=$((SECONDS + 60)); shift
  for service in "$@"; do
    query="${query:+$query >> }{ resource.service.name = \"$service\" }"
  done
  until curl -fsS -m 10 -G "http://localhost:${TEMPO_HOST_PORT}/api/search" --data-urlencode "q=$query" \
      | grep -q '"traceID"'; do
    if (( SECONDS >= deadline )); then
      echo "  FAIL  $label"; failures=$((failures + 1))
      return
    fi
    sleep 3
  done
  echo "  ok    $label"
}
trace "one trace covers the gateway, the cart and the catalogue" api-gateway cart-service catalog-service
trace "one trace follows an order through Kafka and back" api-gateway order-service inventory-service order-service
trace "one trace leads from the payment to the warehouse" payment-service order-service fulfillment-service

echo
if (( failures > 0 )); then
  echo "$failures check(s) failed. Inspect with: docker compose logs <service>"
  exit 1
fi
echo "All API checks passed."
