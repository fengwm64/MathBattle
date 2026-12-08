-- KEYS:
-- [1] metaKey, [2] leaseKey, [3] receiptKey, [4] activeSetKey, [5] roomHashKey, [6] timersKey,
-- [7] p1TicketKey, [8] p1TicketBattleKey, [9] p1ActiveRoomKey, [10] p1SessInfoKey, [11] queueZsetKey,
-- [12] p2TicketKey, [13] p2TicketBattleKey, [14] p2ActiveRoomKey, [15] p2SessInfoKey
-- ARGV:
-- [1] expGen, [2] expRunId, [3] expReplId, [4] leaseToken, [5] battleIdStr, [6] attemptId,
-- [7] maxActiveRoomsStr, [8] isBotStr,
-- [9] p1UserIdStr, [10] p1TicketId, [11] p1ExpectedSessGen, [12] p1ExpectedCapRev,
-- [13] p2UserIdStr, [14] p2TicketId, [15] p2ExpectedSessGen, [16] p2ExpectedCapRev,
-- [17] readyTimerMember, [18] readyDeadlineMsStr, [19] stateJson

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
local leaseToken, battleIdStr, attemptId = ARGV[4], ARGV[5], ARGV[6]
local maxActiveRooms = tonumber(ARGV[7])
local isBot = ARGV[8] == "1"
local p1Id, p1TicketId, p1SessExp, p1CapExp = ARGV[9], ARGV[10], ARGV[11], ARGV[12]
local p2Id, p2TicketId, p2SessExp, p2CapExp = ARGV[13], ARGV[14], ARGV[15], ARGV[16]
local readyMember = ARGV[17]
local readyDeadlineMs = tonumber(ARGV[18])
local stateJson = ARGV[19]

if not string.match(battleIdStr or "", "^%d+$") or not attemptId or attemptId == ""
   or not maxActiveRooms or not readyMember or not readyDeadlineMs or not stateJson then
    return {"ERR", "INVALID_ARGS", ""}
end

local okInc, incErr = assert_incarnation(KEYS[1], expGen, expRunId, expReplId)
if not okInc then
    return {"ERR", incErr, ""}
end

local existingReceipt = redis.call("GET", KEYS[3])
if existingReceipt then
    return {"ALREADY_COMMITTED", existingReceipt}
end

local curLease = redis.call("GET", KEYS[2])
if not curLease or curLease ~= leaseToken then
    return {"ERR", "LEASE_INVALID", curLease or ""}
end

if redis.call("SCARD", KEYS[4]) >= maxActiveRooms then
    return {"ERR", "ROOM_CAPACITY_EXCEEDED", ""}
end

local function validate_player(activeRoomKey, ticketKey, sessInfoKey, ticketIdExp, sessExp, capExp)
    if redis.call("EXISTS", activeRoomKey) == 1 then
        return false, "PLAYER_ALREADY_IN_ROOM"
    end
    local tRaw = redis.call("GET", ticketKey)
    if not tRaw then
        return false, "TICKET_MISSING"
    end
    local okT, tObj = pcall(cjson.decode, tRaw)
    if not okT or type(tObj) ~= "table" or tObj.ticketId ~= ticketIdExp then
        return false, "TICKET_MISMATCH"
    end
    if tostring(tObj.capabilityRev) ~= capExp or tostring(tObj.sessionGen) ~= sessExp then
        return false, "TICKET_STALE_SESSION_OR_CAP"
    end
    local liveSess = redis.call("HGET", sessInfoKey, "sessionGen")
    local liveCapRev = redis.call("HGET", sessInfoKey, "capabilityRev")
    if liveSess ~= sessExp then
        return false, "SESSION_CHANGED"
    end
    if liveCapRev ~= capExp then
        return false, "CAPABILITY_CHANGED"
    end
    return true, ""
end

local okP1, p1Err = validate_player(KEYS[9], KEYS[7], KEYS[10], p1TicketId, p1SessExp, p1CapExp)
if not okP1 then
    return {"ERR", "P1_" .. p1Err, p1Id}
end

if not isBot then
    local okP2, p2Err = validate_player(KEYS[14], KEYS[12], KEYS[15], p2TicketId, p2SessExp, p2CapExp)
    if not okP2 then
        return {"ERR", "P2_" .. p2Err, p2Id}
    end
end

local t = redis.call("TIME")
local nowMs = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)

local roomMarker = battleIdStr .. ":" .. expGen
local receiptObj = {
    battleId = battleIdStr,
    runtimeGen = expGen,
    attemptId = attemptId,
    p1UserId = p1Id,
    p2UserId = p2Id,
    p1TicketId = p1TicketId,
    p2TicketId = p2TicketId,
    committedAtMs = nowMs
}
local receiptJson = cjson.encode(receiptObj)

-- All validations passed -> perform atomic commit
redis.call("DEL", KEYS[7])
redis.call("ZREM", KEYS[11], p1Id)
redis.call("SET", KEYS[8], roomMarker) -- NO TTL
redis.call("SET", KEYS[9], roomMarker)

if not isBot then
    redis.call("DEL", KEYS[12])
    redis.call("ZREM", KEYS[11], p2Id)
    redis.call("SET", KEYS[13], roomMarker) -- NO TTL
    redis.call("SET", KEYS[14], roomMarker)
end

redis.call("SET", KEYS[3], receiptJson) -- NO TTL
redis.call("SADD", KEYS[4], battleIdStr)
redis.call("HSET", KEYS[5],
    "battleId", battleIdStr,
    "runtimeGen", expGen,
    "attemptId", attemptId,
    "roomVersion", "1",
    "phase", "READY",
    "admitted", "0",
    "p1UserId", p1Id,
    "p2UserId", p2Id,
    "p1TicketId", p1TicketId,
    "p2TicketId", p2TicketId,
    "p1_bound_sess", p1SessExp,
    "p2_bound_sess", isBot and "BOT" or p2SessExp,
    "p1_presence_expiry_ms", "0",
    "p2_presence_expiry_ms", "0",
    "p1_presence_timer_member", "",
    "p2_presence_timer_member", "",
    "stateJson", stateJson
)
redis.call("ZADD", KEYS[6], readyDeadlineMs, readyMember)

return {"COMMITTED", receiptJson}
