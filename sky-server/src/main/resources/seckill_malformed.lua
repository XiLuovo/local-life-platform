local recordId = ARGV[1]
local reason = ARGV[2]
local payload = ARGV[3]
local idempotencyTtl = ARGV[4]

local malformedKey = 'seckill:order:malformed:' .. recordId
local dlqType = redis.call('type', 'stream.orders.dlq').ok
local markerType = redis.call('type', malformedKey).ok
local ttl = tonumber(idempotencyTtl)
-- A marker must never stand in for a DLQ write that actually failed.
if (dlqType ~= 'none' and dlqType ~= 'stream') then
    return redis.error_reply('Dead-letter key must be a stream')
end
if (markerType ~= 'none' and markerType ~= 'string') then
    return redis.error_reply('Malformed marker must be a string')
end
if (not ttl or ttl < 1 or ttl % 1 ~= 0) then
    return redis.error_reply('Invalid malformed-message TTL')
end
local firstMalformed = redis.call('exists', malformedKey) == 0

if (firstMalformed) then
    redis.call('xadd', 'stream.orders.dlq', '*',
            'originalRecordId', recordId,
            'reason', reason,
            'payload', payload)
    redis.call('set', malformedKey, '1', 'EX', idempotencyTtl)
end

redis.call('xack', 'stream.orders', 'g1', recordId)
redis.call('del', 'seckill:order:retry:' .. recordId)
if (firstMalformed) then
    return 1
end
return 0
