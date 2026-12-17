-- Adds units of a SKU to a cart. Redis runs a script without interruption, so the limits
-- hold even when the same customer adds from two tabs at once.
-- The cart is a hash: 'id', 'currency', and 'item:<SKU>' = '<quantity> <price> <added at>'.
local cart = KEYS[1]
local sku, quantity, price, currency = ARGV[1], tonumber(ARGV[2]), ARGV[3], ARGV[4]
local now, new_cart_id = ARGV[5], ARGV[6]
local max_items, max_quantity, lifetime = tonumber(ARGV[7]), tonumber(ARGV[8]), ARGV[9]

local added_at = now
local cart_currency = redis.call('HGET', cart, 'currency')
if cart_currency then
  if cart_currency ~= currency then
    return 'CURRENCY_MISMATCH'
  end
  local existing = redis.call('HGET', cart, 'item:' .. sku)
  if existing then
    local old_quantity, _, old_added_at = string.match(existing, '^(%d+) (%d+) (%d+)$')
    quantity = quantity + tonumber(old_quantity)
    added_at = old_added_at
  elseif redis.call('HLEN', cart) - 2 >= max_items then
    return 'CART_FULL'
  end
end
if quantity > max_quantity then
  return 'QUANTITY_LIMIT'
end

if not cart_currency then
  redis.call('HSET', cart, 'id', new_cart_id, 'currency', currency)
end
redis.call('HSET', cart, 'item:' .. sku, quantity .. ' ' .. price .. ' ' .. added_at)
redis.call('EXPIRE', cart, lifetime)
return 'DONE'
