-- Deletes the cart only if it is still the one that was ordered, and not a newer one.
if redis.call('HGET', KEYS[1], 'id') == ARGV[1] then
  redis.call('DEL', KEYS[1])
end
return 'DONE'
