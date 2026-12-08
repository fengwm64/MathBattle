-- KEYS: [1] metaKey, [2] matchTicketKey, [3] ticketBattleKey
-- ARGV: [1] expGen, [2] expRunId, [3] expReplId, [4] ticketId
-- Returns: {"RECOVERING", reason} | {"MATCHING", ticketJson} | {"TICKET_BATTLE", marker} | {"MISS", ""}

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
    return {"RECOVERING", incErr}
end

local ticketId = ARGV[4]
local mt = redis.call("GET", KEYS[2])
if mt then
    local okT, tObj = pcall(cjson.decode, mt)
    if okT and type(tObj) == "table" and tObj.ticketId == ticketId then
        return {"MATCHING", mt}
    end
end

local tb = redis.call("GET", KEYS[3])
if tb then
    return {"TICKET_BATTLE", tb}
end

return {"MISS", ""}
