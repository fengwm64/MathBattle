-- KEYS: [1] metaKey, [2] sessInfoKey, [3] matchTicketKey, [4] queueZsetKey
-- ARGV: [1] expGen, [2] expRunId, [3] expReplId, [4] userIdStr, [5] expectedSessionGen, [6] expectedTicketId
-- Returns: {"OK", status} or {"ERR", reason, detail}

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

local userIdStr, expectedSess, expectedTicketId = ARGV[4], ARGV[5], ARGV[6]
if not string.match(userIdStr or "", "^%d+$") or not string.match(expectedSess or "", "^%d+$") then
    return {"ERR", "INVALID_ARGS", ""}
end

local okInc, incErr = assert_incarnation(KEYS[1], ARGV[1], ARGV[2], ARGV[3])
if not okInc then
    return {"ERR", incErr, ""}
end

local curSess = redis.call("HGET", KEYS[2], "sessionGen")
if not curSess or curSess ~= expectedSess then
    return {"ERR", "STALE_SESSION", curSess or ""}
end

local curTicket = redis.call("GET", KEYS[3])
if not curTicket then
    redis.call("ZREM", KEYS[4], userIdStr)
    return {"OK", "NOT_QUEUED"}
end

local okT, tObj = pcall(cjson.decode, curTicket)
if expectedTicketId and expectedTicketId ~= "" and okT and type(tObj) == "table" and tObj.ticketId ~= expectedTicketId then
    return {"ERR", "TICKET_MISMATCH", tostring(tObj.ticketId)}
end

redis.call("DEL", KEYS[3])
redis.call("ZREM", KEYS[4], userIdStr)
return {"OK", "CANCELLED"}
