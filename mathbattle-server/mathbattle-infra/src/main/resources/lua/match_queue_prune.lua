-- KEYS: [1] matchTicketKey, [2] queueZsetKey
-- ARGV: [1] userIdStr, [2] playlistIdStr
local raw = redis.call("GET", KEYS[1])
if not raw then
    return redis.call("ZREM", KEYS[2], ARGV[1])
end
local ok, obj = pcall(cjson.decode, raw)
if not ok or type(obj) ~= "table" or tonumber(obj.playlistId) ~= tonumber(ARGV[2]) then
    return redis.call("ZREM", KEYS[2], ARGV[1])
end
return 0
