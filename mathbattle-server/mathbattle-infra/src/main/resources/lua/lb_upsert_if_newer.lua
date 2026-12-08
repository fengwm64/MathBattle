-- KEYS[1]: leaderboard zset key (e.g., mb:lb:global:rating)
-- KEYS[2]: leaderboard revision hash key (e.g., mb:lb:global:rev)
-- ARGV[1]: userIdStr
-- ARGV[2]: compositeScoreStr (<= 9e13, exact in IEEE-754 double)
-- ARGV[3]: newRevisionStr (lossless 64-bit unsigned decimal string)
-- Returns: 1 if updated, 0 if skipped (stale/equal), -1 if invalid input

local function cmp_uint_str(a, b)
    a = string.match(a, "^0*(%d+)$") or "0"
    b = string.match(b, "^0*(%d+)$") or "0"
    if #a ~= #b then
        return (#a > #b) and 1 or -1
    end
    if a == b then return 0 end
    return (a > b) and 1 or -1
end

local userId = ARGV[1]
local scoreNum = tonumber(ARGV[2])
local newRev = ARGV[3]

if not userId or userId == "" or not scoreNum or not newRev or not string.match(newRev, "^%d+$") then
    return -1
end

local existingRev = redis.call("HGET", KEYS[2], userId)
if existingRev and string.match(existingRev, "^%d+$") then
    if cmp_uint_str(newRev, existingRev) <= 0 then
        return 0
    end
end

redis.call("ZADD", KEYS[1], scoreNum, userId)
redis.call("HSET", KEYS[2], userId, newRev)
return 1
