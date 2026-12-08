-- KEYS: [1] metaKey, [2] leaseKey, [3] receiptKey
-- ARGV: [1] expGen, [2] expRunId, [3] expReplId, [4] expectedLeaseToken
-- Returns: {"PROVABLY_UNCOMMITTED", detail} or {"RECEIPT_EXISTS"|"LEASE_STILL_ACTIVE"|"INCARNATION_MISMATCH", detail}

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
        return false, "INCARNATION_MISMATCH"
    end
    return true, ""
end

local expectedLease = ARGV[4] or ""
local okInc, incErr = assert_incarnation(KEYS[1], ARGV[1], ARGV[2], ARGV[3])
if not okInc then
    return {incErr, ""}
end

local receipt = redis.call("GET", KEYS[3])
if receipt then
    return {"RECEIPT_EXISTS", receipt}
end

local curLease = redis.call("GET", KEYS[2])
if curLease and expectedLease ~= "" and curLease == expectedLease then
    return {"LEASE_STILL_ACTIVE", curLease}
end

return {"PROVABLY_UNCOMMITTED", curLease or ""}
