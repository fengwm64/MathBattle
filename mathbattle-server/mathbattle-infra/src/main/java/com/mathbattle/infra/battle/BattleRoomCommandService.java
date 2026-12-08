package com.mathbattle.infra.battle;

import com.mathbattle.domain.battle.BattleRoomFsm;
import com.mathbattle.domain.battle.BattleRoomFsm.RoomCommand;
import com.mathbattle.domain.battle.FinishReason;
import com.mathbattle.domain.battle.RoomPhase;
import com.mathbattle.domain.battle.RoomPlayerState;
import com.mathbattle.domain.battle.RoomSnapshot;
import com.mathbattle.domain.battle.TimerType;
import com.mathbattle.domain.common.DomainException;
import com.mathbattle.domain.common.ErrorCode;
import com.mathbattle.domain.port.MessageDeliveryPort;
import com.mathbattle.domain.port.RuntimeMetaPort;
import com.mathbattle.domain.port.RuntimeMetaPort.RuntimeIncarnation;
import com.mathbattle.domain.question.ExactMath;
import com.mathbattle.domain.question.GeneratedQuestion;
import com.mathbattle.domain.user.ClientCapability;
import com.mathbattle.infra.metrics.BattleMetrics;
import com.mathbattle.protocol.ws.WsMessages;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

@Service
public class BattleRoomCommandService {
    private static final Logger log = LoggerFactory.getLogger(BattleRoomCommandService.class);
    private static final int MAX_CAS_RETRIES = 5;

    public record SubmitOutcome(
            boolean idempotentReplay,
            String replayEnvelopeJson,
            WsMessages.AnswerAckPayload ack,
            boolean committed
    ) {
    }

    private final RuntimeMetaPort runtimeMeta;
    private final RedisBattleRoomAdapter roomAdapter;
    private final BattleSnapshotMapper snapshotMapper;
    private final MessageDeliveryPort deliveryPort;
    private final BattleSettlementService settlementService;
    private final BattleMetrics metrics;

    public BattleRoomCommandService(
            RuntimeMetaPort runtimeMeta,
            RedisBattleRoomAdapter roomAdapter,
            BattleSnapshotMapper snapshotMapper,
            MessageDeliveryPort deliveryPort,
            BattleSettlementService settlementService,
            BattleMetrics metrics
    ) {
        this.runtimeMeta = runtimeMeta;
        this.roomAdapter = roomAdapter;
        this.snapshotMapper = snapshotMapper;
        this.deliveryPort = deliveryPort;
        this.settlementService = settlementService;
        this.metrics = metrics;
    }

    public boolean processMarkReady(long userId, String sessionGen, long battleId) {
        return executeCasCommand(
                battleId,
                new RoomCommand.MarkReady(userId, sessionGen),
                RedisBattleRoomAdapter.CasFenceMode.SESSION_ACTIVE,
                userId,
                sessionGen,
                0L,
                null,
                null,
                0L
        ).committed();
    }

    public SubmitOutcome processSubmitAnswer(
            long userId,
            String sessionGen,
            long battleId,
            String actionId,
            int questionIndex,
            String rawAnswer
    ) {
        long startNanos = System.nanoTime();
        if (actionId == null || actionId.isBlank()) {
            throw new DomainException(ErrorCode.BAD_REQUEST, "actionId 不能为空");
        }
        String trimmedAns = rawAnswer == null ? "" : rawAnswer.trim();
        String payloadHash = ExactMath.sha256Hex(questionIndex + ":" + trimmedAns);

        CasExecResult exec = executeCasCommand(
                battleId,
                new RoomCommand.SubmitAnswer(userId, sessionGen, actionId, questionIndex, rawAnswer),
                RedisBattleRoomAdapter.CasFenceMode.SESSION_ACTIVE,
                userId,
                sessionGen,
                0L,
                userId + ":" + actionId,
                payloadHash,
                startNanos
        );
        return new SubmitOutcome(exec.idempotentReplay(), exec.replayJson(), exec.ack(), exec.committed());
    }

    public boolean processSurrender(long userId, String sessionGen, long battleId) {
        return executeCasCommand(
                battleId,
                new RoomCommand.Surrender(userId, sessionGen),
                RedisBattleRoomAdapter.CasFenceMode.SESSION_ACTIVE,
                userId,
                sessionGen,
                0L,
                null,
                null,
                0L
        ).committed();
    }

    public void processReconnect(long userId, String newSessionGen, Set<ClientCapability> clientCaps, long battleId) {
        RuntimeIncarnation inc = runtimeMeta.current();
        var loaded = roomAdapter.loadRoom(inc.runtimeGeneration(), battleId)
                .orElseThrow(() -> new DomainException(ErrorCode.NOT_FOUND, "房间不存在"));

        // Reject reconnect if client capabilities cannot satisfy frozen room questions
        Set<ClientCapability> effectiveCaps = (clientCaps == null || clientCaps.isEmpty())
                ? Set.of(ClientCapability.HANDWRITING_17) : clientCaps;
        for (GeneratedQuestion q : loaded.snapshot().questions()) {
            if (!effectiveCaps.containsAll(q.answerSpec().requiredCapabilities())) {
                throw new DomainException(ErrorCode.CAPABILITY_MISMATCH,
                        "当前端侧能力不兼容该对局题型，需要: " + q.answerSpec().requiredCapabilities());
            }
        }

        executeCasCommand(
                battleId,
                new RoomCommand.Reconnect(userId, newSessionGen),
                RedisBattleRoomAdapter.CasFenceMode.SESSION_REBIND,
                userId,
                newSessionGen,
                0L,
                null,
                null,
                0L
        );
    }

    public boolean processDisconnect(long userId, String expectedSessionGen, long battleId) {
        return executeCasCommand(
                battleId,
                new RoomCommand.Disconnect(userId, expectedSessionGen),
                RedisBattleRoomAdapter.CasFenceMode.SESSION_ACTIVE,
                userId,
                expectedSessionGen,
                0L,
                null,
                null,
                0L
        ).committed();
    }

    public RedisBattleRoomAdapter.HeartbeatResult processHeartbeat(long userId, String sessionGen, long battleId) {
        RuntimeIncarnation inc = runtimeMeta.current();
        long gen = inc.runtimeGeneration();
        var loadedOpt = roomAdapter.loadRoom(gen, battleId);
        if (loadedOpt.isEmpty()) {
            return new RedisBattleRoomAdapter.HeartbeatResult(false, "ROOM_NOT_FOUND", 0L, 0L);
        }
        RoomSnapshot s = loadedOpt.get().snapshot();
        if (!s.isParticipant(userId)) {
            return new RedisBattleRoomAdapter.HeartbeatResult(false, "NOT_PARTICIPANT", 0L, 0L);
        }
        int slot = s.isP1(userId) ? 1 : 2;
        TimerType tType = slot == 1 ? TimerType.PRESENCE_EXPIRE_P1 : TimerType.PRESENCE_EXPIRE_P2;
        String newMember = BattleRoomFsm.formatTimerMember(battleId, tType,
                System.nanoTime() & 0x7FFF_FFFF_FFFF_FFFFL);
        RedisBattleRoomAdapter.HeartbeatResult hb =
                roomAdapter.heartbeat(inc, battleId, userId, slot, sessionGen, newMember);
        if (hb.ok()) {
            String pongJson = snapshotMapper.serializeEnvelope(
                    WsMessages.WsMessageType.PONG,
                    battleId,
                    gen,
                    s.roomVersion(),
                    null,
                    hb.serverTimeMs(),
                    new WsMessages.PongPayload(hb.serverTimeMs(), hb.newExpiryMs())
            );
            deliveryPort.sendToUser(userId, pongJson);
        }
        return hb;
    }

    public boolean processTimerMember(String member) {
        String[] parts = member.split(":");
        if (parts.length != 3) {
            return false;
        }
        long battleId = Long.parseUnsignedLong(parts[0]);
        TimerType timerType = TimerType.valueOf(parts[1]);

        RuntimeIncarnation inc = runtimeMeta.current();
        long gen = inc.runtimeGeneration();
        var loadedOpt = roomAdapter.loadRoom(gen, battleId);
        if (loadedOpt.isEmpty()) {
            roomAdapter.removeTimerMember(gen, member);
            return false;
        }
        RoomSnapshot s = loadedOpt.get().snapshot();

        if (timerType == TimerType.PRESENCE_EXPIRE_P1 || timerType == TimerType.PRESENCE_EXPIRE_P2) {
            RoomPlayerState target = (timerType == TimerType.PRESENCE_EXPIRE_P1) ? s.p1() : s.p2();
            String tracked = s.activeTimerMembers().get(timerType.name());
            if (!Objects.equals(tracked, member)) {
                roomAdapter.removeTimerMember(gen, member);
                return false;
            }
            RedisBattleRoomAdapter.CasFenceMode mode = (timerType == TimerType.PRESENCE_EXPIRE_P1)
                    ? RedisBattleRoomAdapter.CasFenceMode.PRESENCE_P1
                    : RedisBattleRoomAdapter.CasFenceMode.PRESENCE_P2;
            CasExecResult res = executeCasCommand(
                    battleId,
                    new RoomCommand.PresenceExpire(target.userId(), target.boundSessionGen(), target.presenceExpiryMs()),
                    mode,
                    target.userId(),
                    target.boundSessionGen(),
                    target.presenceExpiryMs(),
                    null,
                    null,
                    0L
            );
            if (!res.committed()) {
                var recheck = roomAdapter.loadRoom(gen, battleId);
                if (recheck.isPresent() && !Objects.equals(recheck.get().snapshot().activeTimerMembers().get(timerType.name()), member)) {
                    roomAdapter.removeTimerMember(gen, member);
                }
            }
            return res.committed();
        }

        CasExecResult res = executeCasCommand(
                battleId,
                new RoomCommand.TimerTick(timerType, member),
                RedisBattleRoomAdapter.CasFenceMode.NONE,
                0L,
                "",
                0L,
                null,
                null,
                0L
        );
        if (!res.committed()) {
            var recheck = roomAdapter.loadRoom(gen, battleId);
            if (recheck.isPresent() && !Objects.equals(recheck.get().snapshot().activeTimerMembers().get(timerType.name()), member)) {
                roomAdapter.removeTimerMember(gen, member);
            }
        }
        return res.committed();
    }

    private record CasExecResult(boolean committed, boolean idempotentReplay, String replayJson, WsMessages.AnswerAckPayload ack) {
    }

    private CasExecResult executeCasCommand(
            long battleId,
            RoomCommand cmd,
            RedisBattleRoomAdapter.CasFenceMode fenceMode,
            long fenceUserId,
            String expectedSessGen,
            long expectedPresenceExpMs,
            String actionIdField,
            String payloadHash,
            long answerMetricStartNanos
    ) {
        RuntimeIncarnation inc = runtimeMeta.current();
        long gen = inc.runtimeGeneration();

        for (int attempt = 0; attempt < MAX_CAS_RETRIES; attempt++) {
            var loadedWithTime = roomAdapter.loadRoomWithTime(gen, battleId);
            var loadedOpt = loadedWithTime.room();
            if (loadedOpt.isEmpty()) {
                if (cmd instanceof RoomCommand.SubmitAnswer sa) {
                    var fallback = replayIfStoredAck(gen, battleId, sa, payloadHash, answerMetricStartNanos);
                    if (fallback != null) {
                        return fallback;
                    }
                }
                if ((fenceMode == RedisBattleRoomAdapter.CasFenceMode.SESSION_ACTIVE
                        || fenceMode == RedisBattleRoomAdapter.CasFenceMode.SESSION_REBIND)
                        && fenceUserId > 0L
                        && expectedSessGen != null
                        && !expectedSessGen.isBlank()) {
                    var probe = roomAdapter.lobbyHeartbeat(inc, fenceUserId, expectedSessGen);
                    if (!probe.ok()) {
                        if ("INCARNATION_MISMATCH".equals(probe.reason()) || "META_MISMATCH".equals(probe.reason())) {
                            throw new DomainException(ErrorCode.RECOVERING, probe.reason());
                        }
                        if ("STALE_SESSION".equals(probe.reason())) {
                            throw new DomainException(ErrorCode.UNAUTHORIZED, "WS 会话已过期");
                        }
                    }
                }
                if (answerMetricStartNanos > 0L) {
                    metrics.recordAnswerLatencyNanos(System.nanoTime() - answerMetricStartNanos);
                }
                return new CasExecResult(false, false, null, null);
            }
            RoomSnapshot before = loadedOpt.get().snapshot();
            long nowMs = loadedWithTime.redisTimeMs();
            BattleRoomFsm.FsmOutcome outcome = BattleRoomFsm.apply(before, cmd, nowMs);

            if (!outcome.stateChanged()) {
                if (cmd instanceof RoomCommand.SubmitAnswer sa) {
                    var fallback = replayIfStoredAck(gen, battleId, sa, payloadHash, answerMetricStartNanos);
                    if (fallback != null) {
                        return fallback;
                    }
                    if (outcome.answerResult() != null) {
                        var ar = outcome.answerResult();
                        RoomPlayerState p = before.player(sa.userId());
                        WsMessages.AnswerAckPayload ackDto = new WsMessages.AnswerAckPayload(
                                sa.actionId(), ar.questionIndex(), ar.accepted(), ar.correct(),
                                ar.reason(), ar.cooldownUntilMs(), p.score(), p.combo()
                        );
                        String envJson = snapshotMapper.serializeEnvelope(
                                WsMessages.WsMessageType.ANSWER_ACK, battleId, gen,
                                before.roomVersion(), sa.actionId(), nowMs, ackDto
                        );
                        deliveryPort.sendToUser(sa.userId(), envJson);
                        if (answerMetricStartNanos > 0L) {
                            metrics.recordAnswerLatencyNanos(System.nanoTime() - answerMetricStartNanos);
                        }
                        return new CasExecResult(false, false, null, ackDto);
                    }
                }
                if (answerMetricStartNanos > 0L) {
                    metrics.recordAnswerLatencyNanos(System.nanoTime() - answerMetricStartNanos);
                }
                return new CasExecResult(false, false, null, null);
            }

            RoomSnapshot next = outcome.nextState();
            boolean enteredPlaying = before.phase() != RoomPhase.PLAYING && next.phase() == RoomPhase.PLAYING;
            boolean p1PresenceTouched = enteredPlaying || outcome.enteredSettling()
                    || (cmd instanceof RoomCommand.Reconnect r && before.isP1(r.userId()))
                    || (cmd instanceof RoomCommand.Disconnect d && before.isP1(d.userId()))
                    || (cmd instanceof RoomCommand.PresenceExpire pe && before.isP1(pe.userId()))
                    || next.p1().connected() != before.p1().connected();
            boolean p2PresenceTouched = enteredPlaying || outcome.enteredSettling()
                    || (cmd instanceof RoomCommand.Reconnect r2 && !before.isP1(r2.userId()))
                    || (cmd instanceof RoomCommand.Disconnect d2 && !before.isP1(d2.userId()))
                    || (cmd instanceof RoomCommand.PresenceExpire pe2 && !before.isP1(pe2.userId()))
                    || next.p2().connected() != before.p2().connected();

            String predictedVersion = Long.toUnsignedString(Long.parseUnsignedLong(before.roomVersion()) + 1L);
            WsMessages.AnswerAckPayload ackDto = null;
            String ackEnvelopeJson = "";
            if (outcome.answerResult() != null && cmd instanceof RoomCommand.SubmitAnswer sa) {
                var ar = outcome.answerResult();
                ackDto = new WsMessages.AnswerAckPayload(
                        sa.actionId(), ar.questionIndex(), ar.accepted(), ar.correct(),
                        ar.reason(), ar.cooldownUntilMs(), ar.newScore(), ar.newCombo()
                );
                ackEnvelopeJson = snapshotMapper.serializeEnvelope(
                        WsMessages.WsMessageType.ANSWER_ACK, battleId, gen,
                        predictedVersion, sa.actionId(), nowMs, ackDto
                );
            }

            String effectiveActionField = (ackDto != null) ? actionIdField : "";
            String effectivePayloadHash = (ackDto != null) ? payloadHash : "";
            RedisBattleRoomAdapter.CasResult casRes = roomAdapter.casCommit(
                    inc,
                    before,
                    outcome,
                    fenceMode,
                    fenceUserId,
                    expectedSessGen,
                    expectedPresenceExpMs,
                    effectiveActionField,
                    effectivePayloadHash,
                    ackEnvelopeJson,
                    !p1PresenceTouched,
                    !p2PresenceTouched
            );

            if (casRes.isIdempotentReplay()) {
                deliveryPort.sendToUser(fenceUserId, casRes.secondField());
                if (answerMetricStartNanos > 0L) {
                    metrics.recordAnswerLatencyNanos(System.nanoTime() - answerMetricStartNanos);
                }
                return new CasExecResult(true, true, casRes.secondField(), null);
            }
            if (casRes.isCommitted()) {
                String actualVer = casRes.secondField();
                long commitTimeMs = parseLongOr(casRes.thirdField(), nowMs);
                RoomSnapshot committedSnap = new RoomSnapshot(
                        next.battleId(), next.attemptId(), next.runtimeGeneration(), actualVer,
                        next.rated(), next.battleType(), next.playlistId(), next.modeId(),
                        next.phase(), next.admitted(), next.finishReason(), next.winnerId(),
                        next.p1(), next.p2(), next.questions(), next.readyDeadlineMs(), next.countdownEndMs(),
                        next.matchStartMs(), next.matchDeadlineMs(), next.botNextActionMs(), next.botSeed(),
                        next.finishedAtMs(), next.timerEpisode(), next.activeTimerMembers()
                );

                List<RedisPubSubDeliveryAdapter.PendingDelivery> batch = new ArrayList<>(4);
                if (ackDto != null && !ackEnvelopeJson.isBlank()) {
                    batch.add(new RedisPubSubDeliveryAdapter.PendingDelivery(fenceUserId, ackEnvelopeJson));
                }
                appendViewerSnapshots(batch, committedSnap, actualVer, commitTimeMs);
                if (outcome.enteredSettling()) {
                    appendSettlingFrames(batch, committedSnap, actualVer, commitTimeMs);
                }
                deliverMessages(batch);

                if (answerMetricStartNanos > 0L) {
                    metrics.recordAnswerLatencyNanos(System.nanoTime() - answerMetricStartNanos);
                }
                if (outcome.enteredSettling()) {
                    settlementService.settleBattle(committedSnap.runtimeGeneration(), committedSnap.battleId());
                }
                return new CasExecResult(true, false, null, ackDto);
            }

            String errCode = casRes.secondField();
            if ("IDEMPOTENCY_CONFLICT".equals(errCode)) {
                throw new DomainException(ErrorCode.CONFLICT, "409 IDEMPOTENCY_CONFLICT");
            }
            if (fenceMode == RedisBattleRoomAdapter.CasFenceMode.SESSION_ACTIVE
                    || fenceMode == RedisBattleRoomAdapter.CasFenceMode.SESSION_REBIND) {
                if ("INCARNATION_MISMATCH".equals(errCode) || "META_MISMATCH".equals(errCode)) {
                    throw new DomainException(ErrorCode.RECOVERING, errCode);
                }
                if ("STALE_SESSION".equals(errCode)) {
                    throw new DomainException(ErrorCode.UNAUTHORIZED, "WS 会话已过期");
                }
            }
            if ("VERSION_CONFLICT".equals(errCode) || "TIME_BOUNDARY_CROSSED".equals(errCode)) {
                continue;
            }
            log.debug("CAS aborted for battleId={} reason={} detail={}", battleId, errCode, casRes.thirdField());
            if (answerMetricStartNanos > 0L) {
                metrics.recordAnswerLatencyNanos(System.nanoTime() - answerMetricStartNanos);
            }
            return new CasExecResult(false, false, null, null);
        }
        if (answerMetricStartNanos > 0L) {
            metrics.recordAnswerLatencyNanos(System.nanoTime() - answerMetricStartNanos);
        }
        return new CasExecResult(false, false, null, null);
    }

    private CasExecResult replayIfStoredAck(
            long gen,
            long battleId,
            RoomCommand.SubmitAnswer sa,
            String payloadHash,
            long answerMetricStartNanos
    ) {
        var cachedAck = roomAdapter.lookupIdempotentAck(gen, battleId, sa.userId(), sa.actionId());
        if (cachedAck.isEmpty()) {
            return null;
        }
        var stored = cachedAck.get();
        if (Objects.equals(payloadHash, stored.payloadHash())) {
            deliveryPort.sendToUser(sa.userId(), stored.ackJson());
            if (answerMetricStartNanos > 0L) {
                metrics.recordAnswerLatencyNanos(System.nanoTime() - answerMetricStartNanos);
            }
            return new CasExecResult(true, true, stored.ackJson(), null);
        }
        throw new DomainException(ErrorCode.CONFLICT, "409 IDEMPOTENCY_CONFLICT");
    }

    private void appendViewerSnapshots(
            List<RedisPubSubDeliveryAdapter.PendingDelivery> batch,
            RoomSnapshot s,
            String version,
            long serverTimeMs
    ) {
        if (s.p1().userId() > 0L && s.p1().connected()) {
            String p1Env = snapshotMapper.serializeEnvelope(
                    WsMessages.WsMessageType.ROOM_STATE_SNAPSHOT, s.battleId(), s.runtimeGeneration(),
                    version, null, serverTimeMs,
                    snapshotMapper.toViewerSnapshot(s, s.p1().userId(), serverTimeMs)
            );
            batch.add(new RedisPubSubDeliveryAdapter.PendingDelivery(s.p1().userId(), p1Env));
        }
        if (s.p2().userId() > 0L && s.p2().connected()) {
            String p2Env = snapshotMapper.serializeEnvelope(
                    WsMessages.WsMessageType.ROOM_STATE_SNAPSHOT, s.battleId(), s.runtimeGeneration(),
                    version, null, serverTimeMs,
                    snapshotMapper.toViewerSnapshot(s, s.p2().userId(), serverTimeMs)
            );
            batch.add(new RedisPubSubDeliveryAdapter.PendingDelivery(s.p2().userId(), p2Env));
        }
    }

    private void appendSettlingFrames(
            List<RedisPubSubDeliveryAdapter.PendingDelivery> batch,
            RoomSnapshot s,
            String version,
            long serverTimeMs
    ) {
        String reasonName = s.finishReason() != null ? s.finishReason().name() : FinishReason.COMPLETED.name();
        String settlingEnv = snapshotMapper.serializeEnvelope(
                WsMessages.WsMessageType.ROOM_SETTLING, s.battleId(), s.runtimeGeneration(),
                version, null, serverTimeMs,
                new WsMessages.RoomSettlingPayload(s.battleId(), s.runtimeGeneration(), reasonName)
        );
        if (s.p1().userId() > 0L) {
            batch.add(new RedisPubSubDeliveryAdapter.PendingDelivery(s.p1().userId(), settlingEnv));
        }
        if (s.p2().userId() > 0L) {
            batch.add(new RedisPubSubDeliveryAdapter.PendingDelivery(s.p2().userId(), settlingEnv));
        }
    }

    private void deliverMessages(List<RedisPubSubDeliveryAdapter.PendingDelivery> batch) {
        if (batch.isEmpty()) {
            return;
        }
        if (deliveryPort instanceof RedisPubSubDeliveryAdapter pubSub) {
            pubSub.sendBatch(batch);
            return;
        }
        for (var d : batch) {
            deliveryPort.sendToUser(d.userId(), d.envelopeJson());
        }
    }

    private static long parseLongOr(String s, long fallback) {
        try {
            return Long.parseLong(s);
        } catch (Exception e) {
            return fallback;
        }
    }
}
