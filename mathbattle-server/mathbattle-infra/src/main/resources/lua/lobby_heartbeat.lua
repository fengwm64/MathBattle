-- KEYS: [1] metaKey, [2] sessInfoKey
-- ARGV: [1] expGen, [2] expRunId, [3] expReplId, [4] callerSessionGen
-- Returns: {"OK", nowMsStr} or {"ERR", reason, detail}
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

local okInc, incErr = assert_incarnation(KEYS[1], ARGV[1], ARGV[2], ARGV[3])
if not okInc then
    return {"ERR", incErr, ""}
end

local liveSess = redis.call("HGET", KEYS[2], "sessionGen")
if liveSess ~= ARGV[4] then
    return {"ERR", "STALE_SESSION", tostring(liveSess)}
end

local t = redis.call("TIME")
local nowMs = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
return {"OK", tostring(nowMs)}
