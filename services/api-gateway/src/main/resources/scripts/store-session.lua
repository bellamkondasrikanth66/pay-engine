-- Stores a visitor's session together with its end, so that none can exist without one.
--
-- KEYS[1]  the session
-- ARGV     the expected generation or an empty string for a new session, the end in milliseconds
--          since 1970, then the names and values of the fields
-- Returns  1, or 0 if the session has ended or was reset by another request
local generation = redis.call('HMGET', KEYS[1], 'generation')[1] or ''
if generation ~= ARGV[1] then
    return 0
end
local expires = tonumber(ARGV[2])
local fields = {unpack(ARGV, 3)}
for i = 1, #fields, 2 do
    -- An older answer of the registry can arrive last and must not take back an extension.
    if fields[i] == 'generation' and fields[i + 1] == generation then
        expires = math.max(expires, tonumber(redis.call('HMGET', KEYS[1], 'expires')[1]))
    end
end
redis.call('HSET', KEYS[1], unpack(fields))
redis.call('HSET', KEYS[1], 'expires', string.format('%.0f', expires))
redis.call('PEXPIREAT', KEYS[1], string.format('%.0f', expires))
return 1
