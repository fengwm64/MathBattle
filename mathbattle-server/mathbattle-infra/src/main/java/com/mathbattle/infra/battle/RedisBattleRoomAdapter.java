package com.mathbattle.infra.battle;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mathbattle.domain.battle.BattleRoomFsm;
import com.mathbattle.domain.battle.RoomPhase;
import com.mathbattle.domain.battle.RoomPlayerState;
import com.mathbattle.domain.battle.RoomSnapshot;
import com.mathbattle.domain.battle.TimerType;
import com.mathbattle.domain.port.RuntimeMetaPort.RuntimeIncarnation;
import io.lettuce.core.RedisFuture;
import io.lettuce.core.cluster.api.async.RedisClusterAsyncCommands;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;

@Component
public class RedisBattleRoomAdapter {

    public enum CasFenceMode {
        NONE,
        SESSION_ACTIVE,
        SESSION_REBIND,
        PRESENCE_P1,
        PRESENCE_P2
    }

    public record LoadedRoom(
            RoomSnapshot snapshot,
            boolean admitted,
            String p1BoundSess,
            String p2BoundSess,
            long p1PresenceExpMs,
            long p2PresenceExpMs,
            String p1PresenceTimerMember,
            String p2PresenceTimerMember
    ) {
    }

    public record CasResult(String status, String secondField, String thirdField) {
        public boolean isCommitted() {
            return "COMMITTED".equals(status);
        }

        public boolean isIdempotentReplay() {
            return "IDEMPOTENT_REPLAY".equals(status);
        }
    }

    public record StoredAck(String payloadHash, String ackJson) {
    }

    public record HeartbeatResult(boolean ok, String reason, long serverTimeMs, long newExpiryMs) {
    }

    public record AdmitResult(boolean allowDelivery, String phaseOrReason) {
    }

    public record TicketLookupResult(String status, String payload) {
    }

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    @SuppressWarnings("rawtypes")
    private final DefaultRedisScript<List> roomCasCommitScript;
    @SuppressWarnings("rawtypes")
    private final DefaultRedisScript<List> roomHeartbeatScript;
    @SuppressWarnings("rawtypes")
    private final DefaultRedisScript<List> lobbyHeartbeatScript;
    @SuppressWarnings("rawtypes")
    private final DefaultRedisScript<List> roomMarkAdmittedScript;
    @SuppressWarnings("rawtypes")
    private final DefaultRedisScript<List> roomFinalizeCleanupScript;
    @SuppressWarnings("rawtypes")
    private final DefaultRedisScript<List> ticketLookupScript;

    public RedisBattleRoomAdapter(
            StringRedisTemplate redis,
            ObjectMapper objectMapper,
            @Qualifier("roomCasCommitScript") @SuppressWarnings("rawtypes") DefaultRedisScript<List> roomCasCommitScript,
            @Qualifier("roomHeartbeatScript") @SuppressWarnings("rawtypes") DefaultRedisScript<List> roomHeartbeatScript,
            @Qualifier("lobbyHeartbeatScript") @SuppressWarnings("rawtypes") DefaultRedisScript<List> lobbyHeartbeatScript,
            @Qualifier("roomMarkAdmittedScript") @SuppressWarnings("rawtypes") DefaultRedisScript<List> roomMarkAdmittedScript,
            @Qualifier("roomFinalizeCleanupScript") @SuppressWarnings("rawtypes") DefaultRedisScript<List> roomFinalizeCleanupScript,
            @Qualifier("ticketLookupScript") @SuppressWarnings("rawtypes") DefaultRedisScript<List> ticketLookupScript
    ) {
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.roomCasCommitScript = roomCasCommitScript;
        this.roomHeartbeatScript = roomHeartbeatScript;
        this.lobbyHeartbeatScript = lobbyHeartbeatScript;
        this.roomMarkAdmittedScript = roomMarkAdmittedScript;
        this.roomFinalizeCleanupScript = roomFinalizeCleanupScript;
        this.ticketLookupScript = ticketLookupScript;
    }

    public long readRedisTimeMs() {
        Long t = redis.execute((RedisCallback<Long>) conn -> conn.serverCommands().time(TimeUnit.MILLISECONDS));
        if (t == null) {
            throw new IllegalStateException("Failed to read Redis TIME");
        }
        return t;
    }

    public record LoadedRoomWithTime(Optional<LoadedRoom> room, long redisTimeMs) {
    }

    public LoadedRoomWithTime loadRoomWithTime(long gen, long battleId) {
        byte[] keyBytes = RedisKeys.roomHash(gen, battleId).getBytes(StandardCharsets.UTF_8);
        LoadedRoomWithTime asyncResult = redis.execute((RedisCallback<LoadedRoomWithTime>) conn -> {
            Object nativeConn = conn.getNativeConnection();
            if (!(nativeConn instanceof RedisClusterAsyncCommands<?, ?> rawAsync)) {
                return null;
            }
            @SuppressWarnings("unchecked")
            RedisClusterAsyncCommands<byte[], byte[]> async =
                    (RedisClusterAsyncCommands<byte[], byte[]>) rawAsync;
            try {
                RedisFuture<Map<byte[], byte[]>> mapFut = async.hgetall(keyBytes);
                RedisFuture<List<byte[]>> timeFut = async.time();
                Map<byte[], byte[]> rawBytes = mapFut.get(5, TimeUnit.SECONDS);
                List<byte[]> timeParts = timeFut.get(5, TimeUnit.SECONDS);

                Map<String, String> strMap = null;
                if (rawBytes != null && !rawBytes.isEmpty()) {
                    strMap = new HashMap<>(rawBytes.size() * 2);
                    for (Map.Entry<byte[], byte[]> e : rawBytes.entrySet()) {
                        if (e.getKey() != null && e.getValue() != null) {
                            strMap.put(
                                    new String(e.getKey(), StandardCharsets.UTF_8),
                                    new String(e.getValue(), StandardCharsets.UTF_8)
                            );
                        }
                    }
                }
                Long parsedTime = parseRedisTimeParts(timeParts);
                long timeMs = parsedTime != null ? parsedTime : readRedisTimeMs();
                return new LoadedRoomWithTime(parseLoadedRoom(battleId, strMap), timeMs);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted loading room with time for battleId=" + battleId, ie);
            } catch (Exception e) {
                throw new IllegalStateException("Failed loading room with time for battleId=" + battleId, e);
            }
        });
        if (asyncResult != null) {
            return asyncResult;
        }
        return new LoadedRoomWithTime(loadRoom(gen, battleId), readRedisTimeMs());
    }

    private static Long parseRedisTimeParts(List<byte[]> parts) {
        if (parts == null || parts.size() < 2 || parts.get(0) == null || parts.get(1) == null) {
            return null;
        }
        try {
            long sec = Long.parseLong(new String(parts.get(0), StandardCharsets.UTF_8));
            long micros = Long.parseLong(new String(parts.get(1), StandardCharsets.UTF_8));
            return sec * 1000L + (micros / 1000L);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public Optional<LoadedRoom> loadRoom(long gen, long battleId) {
        Map<Object, Object> h = redis.opsForHash().entries(RedisKeys.roomHash(gen, battleId));
        return parseLoadedRoom(battleId, h);
    }

    private Optional<LoadedRoom> parseLoadedRoom(long battleId, Map<?, ?> h) {
        if (h == null || h.isEmpty()) {
            return Optional.empty();
        }
        String stateJson = str(h.get("stateJson"));
        if (stateJson.isEmpty()) {
            return Optional.empty();
        }
        try {
            RoomSnapshot base = objectMapper.readValue(stateJson, RoomSnapshot.class);
            String liveVersion = nonBlankOr(str(h.get("roomVersion")), base.roomVersion());
            boolean admitted = "1".equals(str(h.get("admitted")));
            String phaseStr = str(h.get("phase"));
            RoomPhase livePhase = phaseStr.isEmpty() ? base.phase() : RoomPhase.valueOf(phaseStr);

            String p1BoundSess = nonBlankOr(str(h.get("p1_bound_sess")), base.p1().boundSessionGen());
            String p2BoundSess = nonBlankOr(str(h.get("p2_bound_sess")), base.p2().boundSessionGen());
            long p1Exp = parseLongOr(str(h.get("p1_presence_expiry_ms")), base.p1().presenceExpiryMs());
            long p2Exp = parseLongOr(str(h.get("p2_presence_expiry_ms")), base.p2().presenceExpiryMs());
            String p1Tm = str(h.get("p1_presence_timer_member"));
            String p2Tm = str(h.get("p2_presence_timer_member"));

            RoomPlayerState overlaidP1 = overlayPlayer(base.p1(), p1BoundSess, p1Exp, livePhase);
            RoomPlayerState overlaidP2 = overlayPlayer(base.p2(), p2BoundSess, p2Exp, livePhase);

            Map<String, String> overlaidTimers = new HashMap<>(base.activeTimerMembers());
            if (livePhase == RoomPhase.PLAYING) {
                if (!p1Tm.isEmpty() && overlaidP1.connected()) {
                    overlaidTimers.put(TimerType.PRESENCE_EXPIRE_P1.name(), p1Tm);
                }
                if (!p2Tm.isEmpty() && overlaidP2.connected()) {
                    overlaidTimers.put(TimerType.PRESENCE_EXPIRE_P2.name(), p2Tm);
                }
            }

            RoomSnapshot overlaid = new RoomSnapshot(
                    base.battleId(), base.attemptId(), base.runtimeGeneration(), liveVersion,
                    base.rated(), base.battleType(), base.playlistId(), base.modeId(),
                    livePhase, admitted, base.finishReason(), base.winnerId(),
                    overloadedPlayerOrSame(overlaidP1), overloadedPlayerOrSame(overlaidP2),
                    base.questions(), base.readyDeadlineMs(), base.countdownEndMs(),
                    base.matchStartMs(), base.matchDeadlineMs(), base.botNextActionMs(),
                    base.botSeed(), base.finishedAtMs(), base.timerEpisode(), overlaidTimers
            );
            return Optional.of(new LoadedRoom(overlaid, admitted, p1BoundSess, p2BoundSess, p1Exp, p2Exp, p1Tm, p2Tm));
        } catch (Exception e) {
            throw new IllegalStateException("Failed to deserialize RoomSnapshot for battleId=" + battleId, e);
        }
    }

    private static RoomPlayerState overlayPlayer(RoomPlayerState p, String boundSess, long livePresenceExp, RoomPhase phase) {
        long effectiveExp = (phase == RoomPhase.PLAYING && p.connected() && p.userId() != BattleRoomFsm.BOT_USER_ID && livePresenceExp > 0L)
                ? livePresenceExp
                : p.presenceExpiryMs();
        return p.withConnection(boundSess, p.connected(), effectiveExp, p.disconnectDeadlineMs());
    }

    private static RoomPlayerState overloadedPlayerOrSame(RoomPlayerState p) {
        return p;
    }

    public Optional<StoredAck> lookupIdempotentAck(long gen, long battleId, long userId, String actionId) {
        if (actionId == null || actionId.isBlank()) {
            return Optional.empty();
        }
        String field = userId + ":" + actionId;
        Object raw = redis.opsForHash().get(RedisKeys.roomAck(gen, battleId), field);
        if (raw == null) {
            return Optional.empty();
        }
        String val = String.valueOf(raw);
        int sep = val.indexOf('|');
        if (sep < 0) {
            return Optional.of(new StoredAck("", val));
        }
        return Optional.of(new StoredAck(val.substring(0, sep), val.substring(sep + 1)));
    }

    @SuppressWarnings("unchecked")
    public CasResult casCommit(
            RuntimeIncarnation inc,
            RoomSnapshot expectedBefore,
            BattleRoomFsm.FsmOutcome outcome,
            CasFenceMode fenceMode,
            long fenceUserId,
            String expectedSessGen,
            long expectedPresenceExpMs,
            String actionIdField,
            String payloadHash,
            String ackJson,
            boolean preserveP1Presence,
            boolean preserveP2Presence
    ) {
        try {
            long gen = inc.runtimeGeneration();
            RoomSnapshot next = outcome.nextState();
            String stateJson = objectMapper.writeValueAsString(next);

            int slot = (fenceUserId == 0L || fenceUserId == expectedBefore.p1().userId()) ? 1 : 2;
            String p1ExpArg = preserveP1Presence ? "PRESERVE" : String.valueOf(next.p1().presenceExpiryMs());
            String p1TmArg = next.activeTimerMembers().getOrDefault(TimerType.PRESENCE_EXPIRE_P1.name(), "");
            String p2ExpArg = preserveP2Presence ? "PRESERVE" : String.valueOf(next.p2().presenceExpiryMs());
            String p2TmArg = next.activeTimerMembers().getOrDefault(TimerType.PRESENCE_EXPIRE_P2.name(), "");

            List<String> args = new ArrayList<>(30);
            args.add(Long.toUnsignedString(gen));
            args.add(inc.redisRunId());
            args.add(inc.redisReplId());
            args.add(Long.toUnsignedString(expectedBefore.battleId()));
            args.add(expectedBefore.roomVersion());
            args.add(String.valueOf(outcome.validFromMs()));
            args.add(String.valueOf(outcome.validUntilMs()));
            args.add(fenceMode.name());
            args.add(String.valueOf(slot));
            args.add(expectedSessGen != null ? expectedSessGen : "");
            args.add(String.valueOf(expectedPresenceExpMs));
            args.add(actionIdField != null ? actionIdField : "");
            args.add(payloadHash != null ? payloadHash : "");
            args.add(ackJson != null ? ackJson : "");
            args.add(next.phase().name());
            args.add(next.p1().boundSessionGen() != null ? next.p1().boundSessionGen() : "");
            args.add(p1ExpArg);
            args.add(p1TmArg);
            args.add(next.p2().boundSessionGen() != null ? next.p2().boundSessionGen() : "");
            args.add(p2ExpArg);
            args.add(p2TmArg);
            args.add(stateJson);
            args.add(outcome.enteredSettling() ? "1" : "0");

            List<String> remTimers = outcome.timersToRemove();
            args.add(String.valueOf(remTimers.size()));
            args.addAll(remTimers);

            List<BattleRoomFsm.ScheduledTimer> addTimers = outcome.timersToAdd();
            args.add(String.valueOf(addTimers.size()));
            for (BattleRoomFsm.ScheduledTimer st : addTimers) {
                args.add(String.valueOf(st.dueEpochMs()));
                args.add(st.member());
            }

            String sessInfoKey = (fenceUserId > 0L) ? RedisKeys.sessInfo(gen, fenceUserId) : RedisKeys.noop(gen);
            List<Object> res = redis.execute(
                    roomCasCommitScript,
                    List.of(
                            RedisKeys.RUNTIME_META,
                            RedisKeys.roomHash(gen, expectedBefore.battleId()),
                            RedisKeys.roomAck(gen, expectedBefore.battleId()),
                            RedisKeys.timers(gen),
                            RedisKeys.settlementPending(gen),
                            sessInfoKey
                    ),
                    args.toArray()
            );
            if (res == null || res.isEmpty()) {
                return new CasResult("ERR", "EMPTY_REPLY", "");
            }
            return new CasResult(
                    String.valueOf(res.get(0)),
                    res.size() > 1 && res.get(1) != null ? String.valueOf(res.get(1)) : "",
                    res.size() > 2 && res.get(2) != null ? String.valueOf(res.get(2)) : ""
            );
        } catch (Exception e) {
            throw new IllegalStateException("roomCasCommit failed", e);
        }
    }

    @SuppressWarnings("unchecked")
    public HeartbeatResult heartbeat(RuntimeIncarnation inc, long battleId, long userId, int slot,
                                     String callerSessionGen, String newTimerMember) {
        long gen = inc.runtimeGeneration();
        List<Object> res = redis.execute(
                roomHeartbeatScript,
                List.of(
                        RedisKeys.RUNTIME_META,
                        RedisKeys.roomHash(gen, battleId),
                        RedisKeys.sessInfo(gen, userId),
                        RedisKeys.timers(gen)
                ),
                Long.toUnsignedString(gen),
                inc.redisRunId(),
                inc.redisReplId(),
                Long.toUnsignedString(battleId),
                String.valueOf(slot),
                callerSessionGen,
                String.valueOf(BattleRoomFsm.PRESENCE_LEASE_MS),
                newTimerMember
        );
        if (res == null || res.isEmpty()) {
            return new HeartbeatResult(false, "EMPTY_REPLY", 0L, 0L);
        }
        String status = String.valueOf(res.get(0));
        if ("OK".equals(status)) {
            return new HeartbeatResult(true, null,
                    parseLongOr(String.valueOf(res.get(1)), 0L),
                    parseLongOr(String.valueOf(res.get(2)), 0L));
        }
        return new HeartbeatResult(false,
                res.size() > 1 ? String.valueOf(res.get(1)) : status, 0L, 0L);
    }

    @SuppressWarnings("unchecked")
    public HeartbeatResult lobbyHeartbeat(RuntimeIncarnation inc, long userId, String callerSessionGen) {
        long gen = inc.runtimeGeneration();
        List<Object> res = redis.execute(
                lobbyHeartbeatScript,
                List.of(RedisKeys.RUNTIME_META, RedisKeys.sessInfo(gen, userId)),
                Long.toUnsignedString(gen),
                inc.redisRunId(),
                inc.redisReplId(),
                callerSessionGen != null ? callerSessionGen : ""
        );
        if (res == null || res.isEmpty()) {
            return new HeartbeatResult(false, "EMPTY_REPLY", 0L, 0L);
        }
        String status = String.valueOf(res.get(0));
        if ("OK".equals(status)) {
            return new HeartbeatResult(true, "OK",
                    res.size() > 1 ? parseLongOr(String.valueOf(res.get(1)), 0L) : 0L,
                    0L);
        }
        return new HeartbeatResult(false,
                res.size() > 1 ? String.valueOf(res.get(1)) : status, 0L, 0L);
    }

    @SuppressWarnings("unchecked")
    public AdmitResult markAdmitted(RuntimeIncarnation inc, long battleId) {
        long gen = inc.runtimeGeneration();
        List<Object> res = redis.execute(
                roomMarkAdmittedScript,
                List.of(RedisKeys.RUNTIME_META, RedisKeys.roomHash(gen, battleId)),
                Long.toUnsignedString(gen),
                inc.redisRunId(),
                inc.redisReplId()
        );
        if (res == null || res.isEmpty()) {
            return new AdmitResult(false, "EMPTY_REPLY");
        }
        String status = String.valueOf(res.get(0));
        String detail = res.size() > 1 && res.get(1) != null ? String.valueOf(res.get(1)) : "";
        return new AdmitResult("ALLOW_DELIVERY".equals(status), detail);
    }

    @SuppressWarnings("unchecked")
    public boolean finalizeCleanup(
            RuntimeIncarnation inc,
            long battleId,
            String attemptId,
            boolean isBot,
            long p1UserId,
            String p1TicketId,
            long p2UserId,
            String p2TicketId,
            List<String> extraTimerMembers
    ) {
        long gen = inc.runtimeGeneration();
        String noopKey = RedisKeys.noop(gen);
        String p1TbKey = (p1TicketId != null && !p1TicketId.isBlank()) ? RedisKeys.ticketBattle(gen, p1TicketId) : noopKey;
        String p2ArKey = (!isBot && p2UserId > 0L) ? RedisKeys.activeRoom(gen, p2UserId) : noopKey;
        String p2TbKey = (!isBot && p2TicketId != null && !p2TicketId.isBlank()) ? RedisKeys.ticketBattle(gen, p2TicketId) : noopKey;
        String receiptKey = (attemptId != null && !attemptId.isBlank()) ? RedisKeys.matchReceipt(gen, attemptId) : noopKey;

        List<String> extra = extraTimerMembers == null ? List.of() : extraTimerMembers;
        List<String> args = new ArrayList<>(8 + extra.size());
        args.add(Long.toUnsignedString(gen));
        args.add(inc.redisRunId());
        args.add(inc.redisReplId());
        args.add(Long.toUnsignedString(battleId));
        args.add(isBot ? "1" : "0");
        args.add(p1TicketId != null ? p1TicketId : "");
        args.add(p2TicketId != null ? p2TicketId : "");
        args.add(String.valueOf(extra.size()));
        args.addAll(extra);

        List<Object> res = redis.execute(
                roomFinalizeCleanupScript,
                List.of(
                        RedisKeys.RUNTIME_META,
                        RedisKeys.roomHash(gen, battleId),
                        RedisKeys.settlementPending(gen),
                        RedisKeys.activeRoomSet(gen),
                        receiptKey,
                        RedisKeys.timers(gen),
                        RedisKeys.roomAck(gen, battleId),
                        RedisKeys.activeRoom(gen, p1UserId),
                        p1TbKey,
                        p2ArKey,
                        p2TbKey
                ),
                args.toArray()
        );
        return res != null && !res.isEmpty() && "OK".equals(String.valueOf(res.get(0)));
    }

    @SuppressWarnings("unchecked")
    public TicketLookupResult lookupTicket(RuntimeIncarnation inc, long userId, String ticketId) {
        long gen = inc.runtimeGeneration();
        List<Object> res = redis.execute(
                ticketLookupScript,
                List.of(
                        RedisKeys.RUNTIME_META,
                        RedisKeys.matchTicket(gen, userId),
                        RedisKeys.ticketBattle(gen, ticketId)
                ),
                Long.toUnsignedString(gen),
                inc.redisRunId(),
                inc.redisReplId(),
                ticketId
        );
        if (res == null || res.isEmpty()) {
            return new TicketLookupResult("RECOVERING", "EMPTY_REPLY");
        }
        return new TicketLookupResult(
                String.valueOf(res.get(0)),
                res.size() > 1 && res.get(1) != null ? String.valueOf(res.get(1)) : ""
        );
    }

    public record DueTimer(String member, long dueAtMs) {
    }

    public List<String> listDueTimers(long gen, long nowMs, int limit) {
        Set<ZSetOperations.TypedTuple<String>> tuples =
                redis.opsForZSet().rangeByScoreWithScores(RedisKeys.timers(gen), 0, nowMs, 0, limit);
        if (tuples == null || tuples.isEmpty()) {
            return List.of();
        }
        return tuples.stream().map(ZSetOperations.TypedTuple::getValue).filter(v -> v != null && !v.isBlank()).toList();
    }

    public List<DueTimer> listDueTimersWithScores(long gen, long nowMs, int limit) {
        Set<ZSetOperations.TypedTuple<String>> tuples =
                redis.opsForZSet().rangeByScoreWithScores(RedisKeys.timers(gen), 0, nowMs, 0, limit);
        if (tuples == null || tuples.isEmpty()) {
            return List.of();
        }
        List<DueTimer> out = new ArrayList<>(tuples.size());
        for (var t : tuples) {
            if (t.getValue() != null && !t.getValue().isBlank() && t.getScore() != null) {
                out.add(new DueTimer(t.getValue(), t.getScore().longValue()));
            }
        }
        return out;
    }

    public Optional<Long> getSettlementPendingScoreMs(long gen, long battleId) {
        Double score = redis.opsForZSet().score(
                RedisKeys.settlementPending(gen), Long.toUnsignedString(battleId));
        return score == null ? Optional.empty() : Optional.of(score.longValue());
    }

    public void deferTimer(long gen, String member, long nextAttemptMs) {
        redis.opsForZSet().add(RedisKeys.timers(gen), member, nextAttemptMs);
    }

    public void removeTimerMember(long gen, String member) {
        redis.opsForZSet().remove(RedisKeys.timers(gen), member);
    }

    public List<Long> listPendingSettlements(long gen, long nowMs, int limit) {
        Set<ZSetOperations.TypedTuple<String>> tuples =
                redis.opsForZSet().rangeByScoreWithScores(RedisKeys.settlementPending(gen), 0, nowMs, 0, limit);
        if (tuples == null || tuples.isEmpty()) {
            return List.of();
        }
        List<Long> ids = new ArrayList<>(tuples.size());
        for (var t : tuples) {
            if (t.getValue() != null && !t.getValue().isBlank()) {
                ids.add(Long.parseUnsignedLong(t.getValue()));
            }
        }
        return ids;
    }

    public void deferSettlement(long gen, long battleId, long nextAttemptMs) {
        redis.opsForZSet().add(RedisKeys.settlementPending(gen), Long.toUnsignedString(battleId), nextAttemptMs);
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static String nonBlankOr(String v, String fallback) {
        return (v != null && !v.isBlank()) ? v : (fallback != null ? fallback : "");
    }

    private static long parseLongOr(String s, long fallback) {
        if (s == null || s.isBlank()) return fallback;
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
