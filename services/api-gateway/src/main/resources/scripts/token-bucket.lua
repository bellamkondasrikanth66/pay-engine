-- Takes one request from a client's token bucket. Redis runs a script without interruption, so
-- two gateways can never take the same token.
--
-- KEYS[1]  the bucket
-- ARGV     requests per period, period in milliseconds, burst
-- Returns  allowed (1 or 0), requests left, milliseconds until one is available, milliseconds
--          until the bucket is full
--
-- One request counts as many units as its period has milliseconds. Each millisecond then
-- returns a whole number of units, and nothing is ever rounded.
local requests = tonumber(ARGV[1])
local unit = tonumber(ARGV[2])
local capacity = tonumber(ARGV[3]) * unit

-- The clock of Redis is the only one, whatever the clocks of the gateways say.
local time = redis.call('TIME')
local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)

-- A bucket that does not exist is full.
local state = redis.call('HMGET', KEYS[1], 'level', 'updated')
local level = tonumber(state[1]) or capacity
local elapsed = math.max(0, now - (tonumber(state[2]) or now))
level = math.min(capacity, level + elapsed * requests)

local allowed = 0
local wait = 0
if level >= unit then
    allowed = 1
    level = level - unit
end
if level < unit then
    wait = math.ceil((unit - level) / requests)
end
local full = math.ceil((capacity - level) / requests)

redis.call('HSET', KEYS[1], 'level', level, 'updated', now)
-- Exactly then it is full again and does not need to exist any more.
redis.call('PEXPIRE', KEYS[1], full)

return {allowed, math.floor(level / unit), wait, full}
