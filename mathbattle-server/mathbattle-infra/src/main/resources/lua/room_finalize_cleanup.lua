-- KEYS:
-- [1] metaKey, [2] roomHashKey, [3] settlementPendingKey, [4] activeSetKey,
-- [5] receiptKey, [6] timersKey, [7] ackHashKey,
-- [8] p1ActiveRoomKey, [9] p1TicketBattleKey, [10] p2ActiveRoomKey, [11] p2TicketBattleKey
-- ARGV: [1] expGen, [2] expRunId, [3] expReplId, [4] battleIdStr, [5] isBotStr, [6] p1TicketId, [7] p2TicketId,
--       [8] remCountStr, [9..] timer members to remove

local function assert_incarnation(metaKey, expGen, expRunId, expReplId)
    local srv = redis.call("INFO", "server")
    local rep = redis.call("INFO", "replication")
    local liveRunId = string.match(srv, "run_id:([%w]+)")
    local liveRole = string.match(rep, "role:([%w]+)")
    local liveReplId = string.match(rep, "master_replid:([%w]+)")
    if liveRole ~= "master" or liveRunId ~= expRunId or liveReplId ~= expReplId then
        return false, "INCARNATION_MISMATCH"
    end
    if redis.call("GET", metaKey) ~= (expGen .. ":" .. expRunId .. ":" .. expReplId) then
        return false, "META_MISMATCH"
    end
    return true, ""
end

local expGen, expRunId, expReplId = ARGV[1], ARGV[2], ARGV[3]
local battleIdStr = ARGV[4]
local isBot = ARGV[5] == "1"
local p1TicketId, p2TicketId = ARGV[6], ARGV[7]
local remCount = tonumber(ARGV[8]) or 0

local okInc, incErr = assert_incarnation(KEYS[1], expGen, expRunId, expReplId)
if not okInc then
    return {"ERR", incErr}
end

local p1Tm = redis.call("HGET", KEYS[2], "p1_presence_timer_member")
local p2Tm = redis.call("HGET", KEYS[2], "p2_presence_timer_member")
if p1Tm and p1Tm ~= "" then redis.call("ZREM", KEYS[6], p1Tm) end
if p2Tm and p2Tm ~= "" then redis.call("ZREM", KEYS[6], p2Tm) end

for i = 1, remCount do
    local m = ARGV[8 + i]
    if m and m ~= "" then
        redis.call("ZREM", KEYS[6], m)
    end
end

if redis.call("EXISTS", KEYS[2]) == 1 then
    redis.call("HSET", KEYS[2], "phase", "CONFIRMED")
    redis.call("EXPIRE", KEYS[2], 300)
end
if redis.call("EXISTS", KEYS[7]) == 1 then
    redis.call("EXPIRE", KEYS[7], 300)
end

redis.call("ZREM", KEYS[3], battleIdStr)
redis.call("SREM", KEYS[4], battleIdStr)
redis.call("DEL", KEYS[5])

local expectedMarker = battleIdStr .. ":" .. expGen
if redis.call("GET", KEYS[8]) == expectedMarker then
    redis.call("DEL", KEYS[8])
end
if p1TicketId and p1TicketId ~= "" and redis.call("GET", KEYS[9]) == expectedMarker then
    redis.call("DEL", KEYS[9])
end
if not isBot then
    if redis.call("GET", KEYS[10]) == expectedMarker then
        redis.call("DEL", KEYS[10])
    end
    if p2TicketId and p2TicketId ~= "" and redis.call("GET", KEYS[11]) == expectedMarker then
        redis.call("DEL", KEYS[11])
    end
end

return {"OK", expectedMarker}
