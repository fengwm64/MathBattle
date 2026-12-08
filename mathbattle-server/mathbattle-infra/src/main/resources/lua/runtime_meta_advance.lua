-- KEYS[1]: mb:runtime:meta
-- ARGV[1]: newGenStr (canonical unsigned decimal string)
-- ARGV[2]: expectedRunId
-- ARGV[3]: expectedReplId
-- Returns: {"OK", newGenStr} or {"ERR", reason, detail}

local function cmp_uint_str(a, b)
    a = string.match(a, "^0*(%d+)$") or "0"
    b = string.match(b, "^0*(%d+)$") or "0"
    if #a ~= #b then
        return (#a > #b) and 1 or -1
    end
    if a == b then return 0 end
    return (a > b) and 1 or -1
end

local newGen = ARGV[1]
local expectedRunId = ARGV[2]
local expectedReplId = ARGV[3]

if not newGen or not string.match(newGen, "^%d+$") then
    return {"ERR", "INVALID_GEN", tostring(newGen)}
end
if not expectedRunId or expectedRunId == "" or not expectedReplId or expectedReplId == "" then
    return {"ERR", "INVALID_INCARNATION", ""}
end

local srv = redis.call("INFO", "server")
local rep = redis.call("INFO", "replication")
local liveRunId = string.match(srv, "run_id:([%w]+)")
local liveRole = string.match(rep, "role:([%w]+)")
local liveReplId = string.match(rep, "master_replid:([%w]+)")

if liveRole ~= "master" or liveRunId ~= expectedRunId or liveReplId ~= expectedReplId then
    return {"ERR", "INCARNATION_MISMATCH", tostring(liveRole) .. ":" .. tostring(liveRunId) .. ":" .. tostring(liveReplId)}
end

local current = redis.call("GET", KEYS[1])
if current then
    local curGen, curRunId, curReplId = string.match(current, "^(%d+):([^:]+):([^:]+)$")
    if curRunId == expectedRunId and curReplId == expectedReplId and curGen then
        if cmp_uint_str(newGen, curGen) <= 0 then
            return {"ERR", "STALE_GENERATION", current}
        end
    end
end

local newVal = newGen .. ":" .. expectedRunId .. ":" .. expectedReplId
redis.call("SET", KEYS[1], newVal)
return {"OK", newVal}
