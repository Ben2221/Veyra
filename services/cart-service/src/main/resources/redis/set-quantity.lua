-- Replaces the quantity and the remembered price of an item that is in the cart.
local cart, field = KEYS[1], 'item:' .. ARGV[1]
local existing = redis.call('HGET', cart, field)
if not existing then
  return 'NOT_IN_CART'
end
local added_at = string.match(existing, '(%d+)$')
redis.call('HSET', cart, field, ARGV[2] .. ' ' .. ARGV[3] .. ' ' .. added_at)
redis.call('EXPIRE', cart, ARGV[4])
return 'DONE'
