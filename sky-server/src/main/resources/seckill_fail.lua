local voucherId = ARGV[1]
local userId = ARGV[2]
local orderId = ARGV[3]
local recordId = ARGV[4]
local stockAction = ARGV[5]
local releaseUser = ARGV[6]
local reason = ARGV[7]
local statusTtl = ARGV[8]
local writeDlq = ARGV[9]

local stockKey = 'seckill:stock:' .. voucherId
local orderKey = 'seckill:order:' .. voucherId
local statusKey = 'seckill:order:status:' .. orderId
local retryKey = 'seckill:order:retry:' .. recordId
local compensationKey = 'seckill:order:compensated:' .. orderId
local finalizationKey = 'seckill:order:finalized:' .. recordId

local function requireType(key, expected)
    local actual = redis.call('type', key).ok
    if (actual ~= 'none' and actual ~= expected) then
        error('Unexpected Redis key type: ' .. key)
    end
end

-- Check predictable runtime errors before mutating anything. Lua is atomic
-- with respect to other clients, but Redis does not roll back a failed script.
requireType(statusKey, 'hash')
requireType(finalizationKey, 'string')
requireType(compensationKey, 'string')
requireType(orderKey, 'set')
requireType(stockKey, 'string')
local ttl = tonumber(statusTtl)
if (not ttl or ttl < 1 or ttl % 1 ~= 0) then
    return redis.error_reply('Invalid finalization TTL')
end
if (stockAction ~= 'NONE' and stockAction ~= 'RESTORE' and stockAction ~= 'ZERO') then
    return redis.error_reply('Invalid stock action')
end
if (stockAction == 'RESTORE' and redis.call('exists', compensationKey) == 0) then
    local stock = tonumber(redis.call('get', stockKey))
    if (not stock or stock < 0 or stock >= 2147483647 or stock % 1 ~= 0) then
        return redis.error_reply('Cannot restore unknown or invalid stock')
    end
end

if (redis.call('hget', statusKey, 'status') == 'SUCCESS') then
    redis.call('xack', 'stream.orders', 'g1', recordId)
    redis.call('del', retryKey)
    return 0
end

-- Redis Lua does not roll back commands when a later command fails.
-- Reject a broken DLQ before writing any finalization or compensation marker.
if (writeDlq == '1') then
    local dlqType = redis.call('type', 'stream.orders.dlq').ok
    if (dlqType ~= 'none' and dlqType ~= 'stream') then
        return redis.error_reply('Dead-letter key must be a stream')
    end
end

local shouldCompensate = stockAction ~= 'NONE' or releaseUser == '1'
local firstFinalization = redis.call('exists', finalizationKey) == 0

if (firstFinalization) then
    -- A replay may have a new Stream ID. Stock compensation belongs to the
    -- order, so use the order-level marker, not only the delivery marker.
    if (shouldCompensate and redis.call('exists', compensationKey) == 0) then
        if (stockAction == 'RESTORE') then
            redis.call('incrby', stockKey, 1)
        elseif (stockAction == 'ZERO') then
            redis.call('set', stockKey, 0)
        end
        if (releaseUser == '1') then
            redis.call('srem', orderKey, userId)
        end
        redis.call('set', compensationKey, '1', 'EX', statusTtl)
    end

    if (writeDlq == '1') then
        redis.call('xadd', 'stream.orders.dlq', '*',
                'originalRecordId', recordId,
                'userId', userId,
                'voucherId', voucherId,
                'id', orderId,
                'reason', reason)
    end
end

redis.call('hset', statusKey,
        'userId', userId,
        'voucherId', voucherId,
        'status', 'FAILED',
        'compensated', redis.call('exists', compensationKey) == 1 and '1' or '0',
        'message', reason)
redis.call('expire', statusKey, statusTtl)
-- A delivery is finalized only after its state and DLQ handoff were written.
redis.call('set', finalizationKey, '1', 'EX', statusTtl)
redis.call('xack', 'stream.orders', 'g1', recordId)
redis.call('del', retryKey)
if (firstFinalization) then
    return 1
end
return 0
