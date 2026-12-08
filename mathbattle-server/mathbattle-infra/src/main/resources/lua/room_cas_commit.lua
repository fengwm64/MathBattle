-- KEYS: [1] metaKey, [2] roomHashKey, [3] ackHashKey, [4] timersKey, [5] settlementPendingKey, [6] sessInfoKey
-- ARGV:
-- [1] expGen, [2] expRunId, [3] expReplId, [4] battleIdStr, [5] expectedRoomVersion,
-- [6] validFromMsStr, [7] validUntilMsStr, [8] fenceMode, [9] fenceSlot,
-- [10] expectedSessGen, [11] expectedPresenceExpiryMs,
-- [12] actionIdField, [13] payloadHash, [14] ackJson,
-- [15] newPhase, [16] newP1BoundSess, [17] newP1PresenceExpMs, [18] newP1TimerMember,
-- [19] newP2BoundSess, [20] newP2PresenceExpMs, [21] newP2TimerMember,
-- [22] newStateJson, [23] addSettlementPendingStr, [24] removeCountStr,
-- [25..24+remN] timer members to remove,
-- [25+remN] addCountStr,
-- pairs (scoreStr, member) for addN timers to add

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
local battleIdStr, expectedVer = ARGV[4], ARGV[5]
local validFromMs = tonumber(ARGV[6])
local validUntilMs = tonumber(ARGV[7])
local fenceMode, fenceSlot = ARGV[8], ARGV[9]
local expectedSess, expectedPresenceExp = ARGV[10], ARGV[11]
local actionIdField, payloadHash, ackJson = ARGV[12], ARGV[13], ARGV[14]
local newPhase = ARGV[15]
local newP1Sess, newP1Exp, newP1Tm = ARGV[16], ARGV[17], ARGV[18]
local newP2Sess, newP2Exp, newP2Tm = ARGV[19], ARGV[20], ARGV[21]
local newStateJson = ARGV[22]
local addSettlement = ARGV[23] == "1"
local remCount = tonumber(ARGV[24])

if not string.match(battleIdStr or "", "^%d+$") or not string.match(expectedVer or "", "^%d+$")
   or not validFromMs or not validUntilMs or not remCount or remCount < 0
   or not newPhase or newPhase == "" or not newStateJson or newStateJson == "" then
    return {"ERR", "INVALID_ARGS", ""}
end

local addCountIdx = 25 + remCount
local addCount = tonumber(ARGV[addCountIdx])
if not addCount or addCount < 0 then
    return {"ERR", "INVALID_ADD_COUNT", ""}
end

local remMembers = {}
for i = 1, remCount do
    local m = ARGV[24 + i]
    if not m or m == "" then
        return {"ERR", "INVALID_REM_MEMBER", ""}
    end
    remMembers[i] = m
end

local addItems = {}
for i = 1, addCount do
    local sIdx = addCountIdx + (i - 1) * 2 + 1
    local mIdx = sIdx + 1
    local sc = tonumber(ARGV[sIdx])
    local mem = ARGV[mIdx]
    if not sc or not mem or mem == "" then
        return {"ERR", "INVALID_ADD_TIMER", ""}
    end
    addItems[i] = {sc, mem}
end

-- All arguments validated before touching state
local okInc, incErr = assert_incarnation(KEYS[1], expGen, expRunId, expReplId)
if not okInc then
    return {"ERR", incErr, ""}
end

local curVer = redis.call("HGET", KEYS[2], "roomVersion")
if not curVer then
    return {"ERR", "ROOM_NOT_FOUND", ""}
end

-- Idempotency pre-check BEFORE roomVersion/phase check
if actionIdField and actionIdField ~= "" then
    local existing = redis.call("HGET", KEYS[3], actionIdField)
    if existing then
        local sep = string.find(existing, "|", 1, true)
        local storedHash = sep and string.sub(existing, 1, sep - 1) or ""
        local storedJson = sep and string.sub(existing, sep + 1) or ""
        if storedHash == payloadHash then
            return {"IDEMPOTENT_REPLAY", storedJson}
        else
            return {"ERR", "IDEMPOTENCY_CONFLICT", actionIdField}
        end
    end
end

if curVer ~= expectedVer then
    return {"ERR", "VERSION_CONFLICT", curVer}
end

local t = redis.call("TIME")
local nowMs = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
if nowMs < validFromMs or nowMs >= validUntilMs then
    return {"ERR", "TIME_BOUNDARY_CROSSED", tostring(nowMs)}
end

if fenceMode == "SESSION_ACTIVE" then
    local liveSess = redis.call("HGET", KEYS[6], "sessionGen")
    local boundSess = redis.call("HGET", KEYS[2], "p" .. fenceSlot .. "_bound_sess")
    if liveSess ~= expectedSess or boundSess ~= expectedSess then
        return {"ERR", "STALE_SESSION", tostring(liveSess) .. ":" .. tostring(boundSess)}
    end
elseif fenceMode == "SESSION_REBIND" then
    local liveSess = redis.call("HGET", KEYS[6], "sessionGen")
    if liveSess ~= expectedSess then
        return {"ERR", "STALE_SESSION", tostring(liveSess)}
    end
elseif fenceMode == "PRESENCE_P1" then
    local bs = redis.call("HGET", KEYS[2], "p1_bound_sess")
    local pe = redis.call("HGET", KEYS[2], "p1_presence_expiry_ms")
    if bs ~= expectedSess or pe ~= expectedPresenceExp then
        return {"ERR", "STALE_PRESENCE", tostring(bs) .. ":" .. tostring(pe)}
    end
elseif fenceMode == "PRESENCE_P2" then
    local bs = redis.call("HGET", KEYS[2], "p2_bound_sess")
    local pe = redis.call("HGET", KEYS[2], "p2_presence_expiry_ms")
    if bs ~= expectedSess or pe ~= expectedPresenceExp then
        return {"ERR", "STALE_PRESENCE", tostring(bs) .. ":" .. tostring(pe)}
    end
elseif fenceMode ~= "NONE" then
    return {"ERR", "INVALID_FENCE_MODE", tostring(fenceMode)}
end

-- Commit atomically
redis.call("HINCRBY", KEYS[2], "roomVersion", 1)
local newVer = redis.call("HGET", KEYS[2], "roomVersion")

redis.call("HSET", KEYS[2],
    "phase", newPhase,
    "p1_bound_sess", newP1Sess,
    "p2_bound_sess", newP2Sess,
    "stateJson", newStateJson
)

if newP1Exp ~= "PRESERVE" then
    local liveP1Tm = redis.call("HGET", KEYS[2], "p1_presence_timer_member")
    if liveP1Tm and liveP1Tm ~= "" and liveP1Tm ~= newP1Tm then
        redis.call("ZREM", KEYS[4], liveP1Tm)
    end
    redis.call("HSET", KEYS[2],
        "p1_presence_expiry_ms", newP1Exp,
        "p1_presence_timer_member", newP1Tm
    )
end

if newP2Exp ~= "PRESERVE" then
    local liveP2Tm = redis.call("HGET", KEYS[2], "p2_presence_timer_member")
    if liveP2Tm and liveP2Tm ~= "" and liveP2Tm ~= newP2Tm then
        redis.call("ZREM", KEYS[4], liveP2Tm)
    end
    redis.call("HSET", KEYS[2],
        "p2_presence_expiry_ms", newP2Exp,
        "p2_presence_timer_member", newP2Tm
    )
end

if actionIdField and actionIdField ~= "" then
    redis.call("HSET", KEYS[3], actionIdField, (payloadHash or "") .. "|" .. (ackJson or ""))
end

for _, m in ipairs(remMembers) do
    redis.call("ZREM", KEYS[4], m)
end

for _, item in ipairs(addItems) do
    redis.call("ZADD", KEYS[4], item[1], item[2])
end

if addSettlement then
    redis.call("ZADD", KEYS[5], nowMs, battleIdStr)
end

return {"COMMITTED", newVer, tostring(nowMs)}
