-- Removes an item, and the whole cart with its last item, so that the next cart gets a new ID.
local cart = KEYS[1]
if redis.call('HDEL', cart, 'item:' .. ARGV[1]) == 1 then
  if redis.call('HLEN', cart) == 2 then
    redis.call('DEL', cart)
  else
    redis.call('EXPIRE', cart, ARGV[2])
  end
end
return 'DONE'
