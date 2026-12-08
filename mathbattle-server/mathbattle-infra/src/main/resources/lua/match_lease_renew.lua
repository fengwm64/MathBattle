-- KEYS: [1] metaKey, [2] leaseKey
-- ARGV: [1] expGen, [2] expRunId, [3] expReplId, [4] leaseToken, [5] ttlMsStr
-- Returns: {"OK", "ACQUIRED"|"RENEWED"} or {"ERR", reason, detail}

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

local leaseToken = ARGV[4]
local ttlMs = tonumber(ARGV[5])
if not leaseToken or leaseToken == "" or not ttlMs or ttlMs <= 0 then
    return {"ERR", "INVALID_ARGS", ""}
end

local okInc, incErr = assert_incarnation(KEYS[1], ARGV[1], ARGV[2], ARGV[3])
if not okInc then
    return {"ERR", incErr, ""}
end

local cur = redis.call("GET", KEYS[2])
if not cur then
    redis.call("SET", KEYS[2], leaseToken, "PX", ttlMs)
    return {"OK", "ACQUIRED"}
end
if cur == leaseToken then
    redis.call("PEXPIRE", KEYS[2], ttlMs)
    return {"OK", "RENEWED"}
end
return {"ERR", "LEASE_LOST", cur}
