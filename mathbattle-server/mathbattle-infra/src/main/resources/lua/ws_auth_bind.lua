-- KEYS: [1] metaKey, [2] sessSeqKey, [3] capSeqKey, [4] sessInfoKey, [5] matchTicketKey
-- ARGV: [1] expGen, [2] expRunId, [3] expReplId, [4] nodeId, [5] connId, [6] capabilitiesJson
-- Returns: {"OK", newSessGen, newCapRev, oldNodeId, oldConnId} or {"ERR", reason, detail}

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
local nodeId, connId, capabilitiesJson = ARGV[4], ARGV[5], ARGV[6]

if not nodeId or nodeId == "" or not connId or connId == "" or not capabilitiesJson or capabilitiesJson == "" then
    return {"ERR", "INVALID_ARGS", ""}
end

local okCaps, parsedCaps = pcall(cjson.decode, capabilitiesJson)
if not okCaps or type(parsedCaps) ~= "table" then
    return {"ERR", "INVALID_CAPABILITIES", ""}
end

local okInc, incErr = assert_incarnation(KEYS[1], expGen, expRunId, expReplId)
if not okInc then
    return {"ERR", incErr, ""}
end

local t = redis.call("TIME")
local nowMs = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)

local oldNodeId = redis.call("HGET", KEYS[4], "nodeId") or ""
local oldConnId = redis.call("HGET", KEYS[4], "connId") or ""
local oldCapJson = redis.call("HGET", KEYS[4], "capabilitiesJson")
local oldCapRev = redis.call("HGET", KEYS[4], "capabilityRev")

redis.call("INCR", KEYS[2])
local newSessGen = redis.call("GET", KEYS[2])

local newCapRev
if oldCapJson and oldCapJson == capabilitiesJson and oldCapRev and string.match(oldCapRev, "^%d+$") then
    newCapRev = oldCapRev
else
    redis.call("INCR", KEYS[3])
    newCapRev = redis.call("GET", KEYS[3])
end

redis.call("HSET", KEYS[4],
    "nodeId", nodeId,
    "connId", connId,
    "sessionGen", newSessGen,
    "capabilitiesJson", capabilitiesJson,
    "capabilityRev", newCapRev,
    "updatedAtMs", tostring(nowMs)
)

-- Only sync queued ticket metadata if capabilities stayed compatible (unchanged).
-- If capabilities changed on reconnect, leave queued ticket unrefreshed so match_commit detects capabilityRev mismatch.
if oldCapJson and oldCapJson == capabilitiesJson then
    local curTicket = redis.call("GET", KEYS[5])
    if curTicket then
        local okT, tObj = pcall(cjson.decode, curTicket)
        if okT and type(tObj) == "table" then
            tObj.sessionGen = newSessGen
            tObj.capabilityRev = newCapRev
            tObj.capabilities = parsedCaps
            redis.call("SET", KEYS[5], cjson.encode(tObj), "KEEPTTL")
        end
    end
end

if oldConnId == connId then
    oldNodeId = ""
    oldConnId = ""
end

return {"OK", newSessGen, newCapRev, oldNodeId, oldConnId}
