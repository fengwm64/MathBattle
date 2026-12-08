-- KEYS: [1] metaKey, [2] sessInfoKey
-- ARGV: [1] expGen, [2] expRunId, [3] expReplId, [4] expectedSessionGen
-- Returns: {"OK", expectedSessionGen} or {"SKIPPED", currentSessionGen} or {"ERR", reason}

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

local expectedSess = ARGV[4]
if not expectedSess or not string.match(expectedSess, "^%d+$") then
    return {"ERR", "INVALID_SESSION_GEN"}
end

local okInc, incErr = assert_incarnation(KEYS[1], ARGV[1], ARGV[2], ARGV[3])
if not okInc then
    return {"ERR", incErr}
end

local curSess = redis.call("HGET", KEYS[2], "sessionGen")
if curSess and curSess == expectedSess then
    redis.call("HSET", KEYS[2], "nodeId", "", "connId", "")
    return {"OK", expectedSess}
end
return {"SKIPPED", curSess or ""}
