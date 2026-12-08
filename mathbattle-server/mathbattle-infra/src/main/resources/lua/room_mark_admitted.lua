-- KEYS: [1] metaKey, [2] roomHashKey
-- ARGV: [1] expGen, [2] expRunId, [3] expReplId
-- Returns: {"ALLOW_DELIVERY", phase} or {"SUPPRESS_DELIVERY", phase} or {"ERR", reason}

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
    return {"ERR", incErr}
end

local phase = redis.call("HGET", KEYS[2], "phase")
if not phase then
    return {"SUPPRESS_DELIVERY", "MISSING"}
end

if phase == "READY" or phase == "COUNTDOWN" or phase == "PLAYING" then
    redis.call("HSET", KEYS[2], "admitted", "1")
    return {"ALLOW_DELIVERY", phase}
end

return {"SUPPRESS_DELIVERY", phase}
