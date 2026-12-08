-- KEYS: [1] metaKey, [2] sessInfoKey, [3] activeRoomKey, [4] matchTicketKey, [5] queueZsetKey
-- ARGV: [1] expGen, [2] expRunId, [3] expReplId, [4] userIdStr, [5] expectedSessionGen,
--       [6] playlistIdStr, [7] ticketId, [8] ratingStr, [9] rdStr, [10] requiredCapsJson
-- Returns: {"OK", ticketJson} or {"ERR", reason, detail}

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

local userIdStr, expectedSess = ARGV[4], ARGV[5]
local playlistIdStr, ticketId = ARGV[6], ARGV[7]
local ratingNum, rdNum = tonumber(ARGV[8]), tonumber(ARGV[9])
local reqCapsJson = ARGV[10]

if not string.match(userIdStr or "", "^%d+$") or not string.match(expectedSess or "", "^%d+$")
   or not string.match(playlistIdStr or "", "^%d+$") or not ticketId or ticketId == ""
   or not ratingNum or not rdNum or not reqCapsJson then
    return {"ERR", "INVALID_ARGS", ""}
end

local okReq, reqCaps = pcall(cjson.decode, reqCapsJson)
if not okReq or type(reqCaps) ~= "table" then
    return {"ERR", "INVALID_REQUIRED_CAPS", ""}
end

local okInc, incErr = assert_incarnation(KEYS[1], ARGV[1], ARGV[2], ARGV[3])
if not okInc then
    return {"ERR", incErr, ""}
end

local curSess = redis.call("HGET", KEYS[2], "sessionGen")
if not curSess or curSess ~= expectedSess then
    return {"ERR", "STALE_SESSION", curSess or ""}
end

local capsJson = redis.call("HGET", KEYS[2], "capabilitiesJson")
local capRev = redis.call("HGET", KEYS[2], "capabilityRev")
if not capsJson or not capRev then
    return {"ERR", "SESSION_CAPABILITIES_MISSING", ""}
end

local okUserCaps, userCaps = pcall(cjson.decode, capsJson)
if not okUserCaps or type(userCaps) ~= "table" then
    return {"ERR", "CORRUPT_CAPABILITIES", ""}
end

local capSet = {}
for _, c in ipairs(userCaps) do
    capSet[c] = true
end
for _, req in ipairs(reqCaps) do
    if not capSet[req] then
        return {"ERR", "CAPABILITY_MISMATCH", tostring(req)}
    end
end

local activeRoom = redis.call("GET", KEYS[3])
if activeRoom then
    return {"ERR", "ALREADY_IN_ROOM", activeRoom}
end

local existingTicket = redis.call("GET", KEYS[4])
if existingTicket then
    local okEx, exObj = pcall(cjson.decode, existingTicket)
    if okEx and type(exObj) == "table" and exObj.ticketId == ticketId then
        return {"OK", existingTicket}
    end
    return {"ERR", "ALREADY_QUEUED", existingTicket}
end

local t = redis.call("TIME")
local nowMs = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)

local ticketObj = {
    userId = userIdStr,
    ticketId = ticketId,
    playlistId = tonumber(playlistIdStr),
    rating = ratingNum,
    rd = rdNum,
    enqueuedAtMs = nowMs,
    sessionGen = expectedSess,
    capabilityRev = capRev,
    capabilities = userCaps
}
local encoded = cjson.encode(ticketObj)
redis.call("SET", KEYS[4], encoded, "EX", 1800)
redis.call("ZADD", KEYS[5], nowMs, userIdStr)

return {"OK", encoded}
