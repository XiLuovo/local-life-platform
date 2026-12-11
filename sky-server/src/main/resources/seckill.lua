local voucherId = ARGV[1]
local userId = ARGV[2]
local orderId = ARGV[3]

local stockKey = 'seckill:stock:' .. voucherId
local orderKey = 'seckill:order:' .. voucherId
local statusKey = 'seckill:order:status:' .. orderId
local statusTtl = ARGV[4]

local stock = tonumber(redis.call('get', stockKey))
if (stock == nil) then
    return 3
end
if (stock <= 0) then
    return 1
end

if (redis.call('sismember', orderKey, userId) == 1) then
    return 2
end

redis.call('incrby', stockKey, -1)
redis.call('sadd', orderKey, userId)
redis.call('hset', statusKey,
        'userId', userId,
        'voucherId', voucherId,
        'status', 'PENDING',
        'compensated', '0',
        'message', '')
redis.call('expire', statusKey, statusTtl)
redis.call('xadd', 'stream.orders', '*', 'userId', userId, 'voucherId', voucherId, 'id', orderId)
return 0
