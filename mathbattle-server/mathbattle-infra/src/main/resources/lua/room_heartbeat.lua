-- KEYS: [1] metaKey, [2] roomHashKey, [3] sessInfoKey, [4] timersKey
-- ARGV: [1] expGen, [2] expRunId, [3] expReplId, [4] battleIdStr, [5] slotStr ("1"|"2"),
--       [6] callerSessionGen, [7] leaseDurationMsStr, [8] newTimerMember
-- Returns: {"OK", nowMsStr, newExpiryMsStr} or {"ERR", reason, detail}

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

local slotStr = ARGV[5]
local callerSess = ARGV[6]
local leaseDurationMs = tonumber(ARGV[7])
local newTimerMember = ARGV[8]

if (slotStr ~= "1" and slotStr ~= "2") or not callerSess or callerSess == ""
   or not leaseDurationMs or leaseDurationMs <= 0 or not newTimerMember or newTimerMember == "" then
    return {"ERR", "INVALID_ARGS", ""}
end

local okInc, incErr = assert_incarnation(KEYS[1], ARGV[1], ARGV[2], ARGV[3])
if not okInc then
    return {"ERR", incErr, ""}
end

local liveSess = redis.call("HGET", KEYS[3], "sessionGen")
if liveSess ~= callerSess then
    return {"ERR", "STALE_SESSION", tostring(liveSess)}
end

local phase = redis.call("HGET", KEYS[2], "phase")
if phase ~= "READY" and phase ~= "COUNTDOWN" and phase ~= "PLAYING" then
    return {"ERR", "ROOM_NOT_ACTIVE", tostring(phase)}
end

local boundSess = redis.call("HGET", KEYS[2], "p" .. slotStr .. "_bound_sess")
if boundSess ~= callerSess then
    return {"ERR", "SESSION_NOT_BOUND", tostring(boundSess)}
end

local t = redis.call("TIME")
local nowMs = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)

if phase ~= "PLAYING" then
    return {"OK", tostring(nowMs), "0"}
end

local expField = "p" .. slotStr .. "_presence_expiry_ms"
local tmField = "p" .. slotStr .. "_presence_timer_member"
local storedExp = tonumber(redis.call("HGET", KEYS[2], expField) or "0")

-- Expired leases MUST NOT be resurrected by late heartbeats
if not storedExp or storedExp == 0 or nowMs >= storedExp then
    return {"ERR", "LEASE_EXPIRED", tostring(nowMs)}
end

local candidate = nowMs + leaseDurationMs
local newExp = (storedExp > candidate) and storedExp or candidate

local oldMember = redis.call("HGET", KEYS[2], tmField)
if oldMember and oldMember ~= "" then
    redis.call("ZREM", KEYS[4], oldMember)
end

redis.call("ZADD", KEYS[4], newExp, newTimerMember)
redis.call("HSET", KEYS[2], expField, tostring(newExp), tmField, newTimerMember)

return {"OK", tostring(nowMs), tostring(newExp)}
