package com.mathbattle.infra.battle;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mathbattle.domain.battle.BattleRoomFsm;
import com.mathbattle.domain.battle.FinishReason;
import com.mathbattle.domain.battle.PlayerAnswerRecord;
import com.mathbattle.domain.battle.RoomPlayerState;
import com.mathbattle.domain.battle.RoomSnapshot;
import com.mathbattle.domain.port.CatalogRepositoryPort;
import com.mathbattle.domain.port.MessageDeliveryPort;
import com.mathbattle.domain.port.RuntimeMetaPort;
import com.mathbattle.domain.question.ModeSpec;
import com.mathbattle.domain.rating.Glicko2Calculator;
import com.mathbattle.infra.metrics.BattleMetrics;
import com.mathbattle.infra.persistence.UtcTime;
import com.mathbattle.infra.persistence.entity.BattleRecordEntity;
import com.mathbattle.infra.persistence.entity.OutboxEventEntity;
import com.mathbattle.infra.persistence.entity.SysRuntimeMetaEntity;
import com.mathbattle.infra.persistence.entity.SysUserEntity;
import com.mathbattle.infra.persistence.mapper.BattleAnswerDetailMapper;
import com.mathbattle.infra.persistence.mapper.BattleRecordMapper;
import com.mathbattle.infra.persistence.mapper.OutboxEventMapper;
import com.mathbattle.infra.persistence.mapper.SysRuntimeMetaMapper;
import com.mathbattle.infra.persistence.mapper.SysUserMapper;
import com.mathbattle.infra.persistence.mapper.UserErrorbookMapper;
import com.mathbattle.protocol.event.BattleConfirmedEvent;
import com.mathbattle.protocol.ws.WsMessages;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class BattleSettlementService {
    private static final Logger log = LoggerFactory.getLogger(BattleSettlementService.class);
    private static final int DAILY_BOT_REWARD_CAP = 5;

    public record SettleResult(
            boolean settled,
            String status,
            String finishReason,
            Long confirmedAtMs,
            WsMessages.GameOverPayload gameOver
    ) {
    }

    private final RuntimeMetaPort runtimeMeta;
    private final RedisBattleRoomAdapter roomAdapter;
    private final BattleRecordMapper battleMapper;
    private final SysRuntimeMetaMapper runtimeMetaMapper;
    private final SysUserMapper userMapper;
    private final BattleAnswerDetailMapper answerDetailMapper;
    private final UserErrorbookMapper errorbookMapper;
    private final OutboxEventMapper outboxMapper;
    private final CatalogRepositoryPort catalogRepo;
    private final BattleSnapshotMapper snapshotMapper;
    private final MessageDeliveryPort deliveryPort;
    private final TransactionTemplate txTemplate;
    private final ObjectMapper objectMapper;
    private final BattleMetrics metrics;

    public BattleSettlementService(
            RuntimeMetaPort runtimeMeta,
            RedisBattleRoomAdapter roomAdapter,
            BattleRecordMapper battleMapper,
            SysRuntimeMetaMapper runtimeMetaMapper,
            SysUserMapper userMapper,
            BattleAnswerDetailMapper answerDetailMapper,
            UserErrorbookMapper errorbookMapper,
            OutboxEventMapper outboxMapper,
            CatalogRepositoryPort catalogRepo,
            BattleSnapshotMapper snapshotMapper,
            MessageDeliveryPort deliveryPort,
            TransactionTemplate txTemplate,
            ObjectMapper objectMapper,
            BattleMetrics metrics
    ) {
        this.runtimeMeta = runtimeMeta;
        this.roomAdapter = roomAdapter;
        this.battleMapper = battleMapper;
        this.runtimeMetaMapper = runtimeMetaMapper;
        this.userMapper = userMapper;
        this.answerDetailMapper = answerDetailMapper;
        this.errorbookMapper = errorbookMapper;
        this.outboxMapper = outboxMapper;
        this.catalogRepo = catalogRepo;
        this.snapshotMapper = snapshotMapper;
        this.deliveryPort = deliveryPort;
        this.txTemplate = txTemplate;
        this.objectMapper = objectMapper;
        this.metrics = metrics;
    }

    public SettleResult settleBattle(long expectedGen, long battleId) {
        RoomSnapshot redisSnap = roomAdapter.loadRoom(expectedGen, battleId)
                .map(RedisBattleRoomAdapter.LoadedRoom::snapshot)
                .orElse(null);
        return settleInternal(expectedGen, battleId, redisSnap, false);
    }

    public SettleResult settleReadyTimeout(long expectedGen, long battleId) {
        RoomSnapshot redisSnap = roomAdapter.loadRoom(expectedGen, battleId)
                .map(RedisBattleRoomAdapter.LoadedRoom::snapshot)
                .orElse(null);
        return settleInternal(expectedGen, battleId, redisSnap, true);
    }

    private SettleResult settleInternal(long expectedGen, long battleId, RoomSnapshot redisSnap, boolean forceReadyTimeout) {
        FinishReason reason = forceReadyTimeout
                ? FinishReason.READY_TIMEOUT
                : (redisSnap != null && redisSnap.finishReason() != null ? redisSnap.finishReason() : FinishReason.COMPLETED);

        SettleResult txResult = txTemplate.execute(status -> {
            SysRuntimeMetaEntity meta = runtimeMetaMapper.selectForShare();
            if (meta == null || meta.getRuntimeGeneration() != expectedGen) {
                log.warn("Aborted settlement for battleId={} because runtimeGen moved from {} to {}",
                        battleId, expectedGen, meta != null ? meta.getRuntimeGeneration() : null);
                return new SettleResult(false, "STALE_GENERATION", "STALE_GENERATION", null, null);
            }

            BattleRecordEntity row = battleMapper.selectByIdForUpdate(battleId);
            if (row == null) {
                return new SettleResult(false, "NOT_FOUND", "NOT_FOUND", null, null);
            }

            // Already durably finalized by another worker or rollover; still clean up Redis if needed
            if (!"INIT".equals(row.getStatus()) && !"ACTIVE".equals(row.getStatus())) {
                WsMessages.GameOverPayload go = row.getConfirmedAtMs() != null
                        ? snapshotMapper.toGameOverFromRow(row)
                        : null;
                return new SettleResult(true, row.getStatus(), row.getFinishReason(), row.getConfirmedAtMs(), go);
            }

            if (reason == FinishReason.READY_TIMEOUT) {
                return settleReadyTimeoutLocked(row);
            }

            return settleFinishedLocked(row, redisSnap, reason);
        });

        if (txResult == null || !txResult.settled()) {
            return txResult != null ? txResult : new SettleResult(false, "ERROR", "ERROR", null, null);
        }

        // Post-commit Redis cleanup & push notification (never holds MySQL lock)
        try {
            var inc = runtimeMeta.current();
            if (inc.runtimeGeneration() == expectedGen) {
                Optional<Long> settlingEnteredMs = roomAdapter.getSettlementPendingScoreMs(expectedGen, battleId);
                settlingEnteredMs.ifPresent(enteredMs ->
                        metrics.recordSettlementAgeMs(Math.max(0L, roomAdapter.readRedisTimeMs() - enteredMs)));
                BattleRecordEntity latest = battleMapper.selectById(battleId);
                String attemptId = redisSnap != null ? redisSnap.attemptId() : (latest != null ? latest.getAttemptId() : "");
                boolean isBot = latest != null ? (latest.getPlayer2Id() == BattleRoomFsm.BOT_USER_ID)
                        : (redisSnap != null && redisSnap.p2().userId() == BattleRoomFsm.BOT_USER_ID);
                long p1Id = latest != null ? latest.getPlayer1Id() : (redisSnap != null ? redisSnap.p1().userId() : 0L);
                String p1Ticket = latest != null ? latest.getPlayer1TicketId() : (redisSnap != null ? redisSnap.p1().ticketId() : "");
                long p2Id = latest != null ? latest.getPlayer2Id() : (redisSnap != null ? redisSnap.p2().userId() : 0L);
                String p2Ticket = latest != null ? latest.getPlayer2TicketId() : (redisSnap != null ? redisSnap.p2().ticketId() : "");
                List<String> extraTimers = redisSnap != null
                        ? new ArrayList<>(redisSnap.activeTimerMembers().values())
                        : List.of();
                roomAdapter.finalizeCleanup(inc, battleId, attemptId, isBot, p1Id, p1Ticket, p2Id, p2Ticket, extraTimers);

                if (txResult.gameOver() != null && txResult.confirmedAtMs() != null) {
                    String envJson = snapshotMapper.serializeEnvelope(
                            WsMessages.WsMessageType.GAME_OVER,
                            battleId,
                            expectedGen,
                            redisSnap != null ? redisSnap.roomVersion() : "final",
                            null,
                            txResult.confirmedAtMs(),
                            txResult.gameOver()
                    );
                    if (p1Id > 0L) {
                        deliveryPort.sendToUser(p1Id, envJson);
                    }
                    if (!isBot && p2Id > 0L) {
                        deliveryPort.sendToUser(p2Id, envJson);
                    }
                }
            }
        } catch (Exception e) {
            log.warn("Post-commit Redis cleanup failed for battleId={}", battleId, e);
        }

        return txResult;
    }

    private SettleResult settleReadyTimeoutLocked(BattleRecordEntity row) {
        long nowMs = battleMapper.selectUtcNowMs();
        LocalDateTime nowUtc = UtcTime.toUtcLocalDateTime(Instant.ofEpochMilli(nowMs));
        if ("INIT".equals(row.getStatus())) {
            // Leader had not yet committed SQL admission -> silent COMMIT_ABORTED (confirmed_at_ms = NULL)
            battleMapper.finalizeAborted(row.getId(), FinishReason.COMMIT_ABORTED.name(), null, nowUtc);
            return new SettleResult(true, "ABORTED", FinishReason.COMMIT_ABORTED.name(), null, null);
        }

        // Row is ACTIVE -> user-visible ABORTED / READY_TIMEOUT with non-null confirmed_at_ms
        battleMapper.finalizeAborted(row.getId(), FinishReason.READY_TIMEOUT.name(), nowMs, nowUtc);
        WsMessages.GameOverPayload go = new WsMessages.GameOverPayload(
                row.getId(),
                row.getRuntimeGeneration(),
                "ABORTED",
                FinishReason.READY_TIMEOUT.name(),
                Boolean.TRUE.equals(row.getIsRated()),
                nowMs,
                null,
                0,
                0,
                0.0,
                0.0,
                row.getPlayer1Id(),
                row.getPlayer2Id()
        );
        return new SettleResult(true, "ABORTED", FinishReason.READY_TIMEOUT.name(), nowMs, go);
    }

    private SettleResult settleFinishedLocked(BattleRecordEntity row, RoomSnapshot redisSnap, FinishReason reason) {
        boolean isBot = row.getPlayer2Id() == BattleRoomFsm.BOT_USER_ID;
        long p1Id = row.getPlayer1Id();
        long p2Id = row.getPlayer2Id();

        List<Long> lockIds = new ArrayList<>(2);
        lockIds.add(p1Id);
        if (!isBot && p2Id > 0L && p2Id != p1Id) {
            lockIds.add(p2Id);
        }
        lockIds.sort(Comparator.naturalOrder());
        List<SysUserEntity> lockedUsers = userMapper.selectByIdsOrderedForUpdate(lockIds);
        Map<Long, SysUserEntity> userById = new HashMap<>(2);
        for (SysUserEntity u : lockedUsers) {
            userById.put(u.getId(), u);
        }

        long confirmedAtMs = battleMapper.selectUtcNowMs();
        Instant confirmedInstant = Instant.ofEpochMilli(confirmedAtMs);
        LocalDateTime finishedAtUtc = UtcTime.toUtcLocalDateTime(confirmedInstant);

        int p1Score = redisSnap != null ? redisSnap.p1().score() : 0;
        int p2Score = redisSnap != null ? redisSnap.p2().score() : 0;
        int p1TimeMs = redisSnap != null ? (int) Math.min(Integer.MAX_VALUE, redisSnap.p1().totalTimeMs()) : 0;
        int p2TimeMs = redisSnap != null ? (int) Math.min(Integer.MAX_VALUE, redisSnap.p2().totalTimeMs()) : 0;
        Long winnerId = redisSnap != null ? redisSnap.winnerId() : null;

        double p1Delta = 0.0;
        double p2Delta = 0.0;
        double p1NewRating;
        double p2NewRating;
        long p1NewRev;
        long p2NewRev = 0L;

        SysUserEntity u1 = userById.get(p1Id);
        SysUserEntity u2 = isBot ? null : userById.get(p2Id);
        if (u1 == null) {
            throw new IllegalStateException("Missing P1 sys_user row id=" + p1Id);
        }
        p1NewRating = u1.getRating().doubleValue();
        p1NewRev = u1.getRatingRevision();
        p2NewRating = u2 != null ? u2.getRating().doubleValue() : 1500.0;
        if (u2 != null) {
            p2NewRev = u2.getRatingRevision();
        }

        if (Boolean.TRUE.equals(row.getIsRated()) && !isBot && u2 != null) {
            double s1 = winnerId == null ? 0.5 : (winnerId.equals(p1Id) ? 1.0 : 0.0);
            double s2 = 1.0 - s1;

            Long u1LastMs = u1.getLastRankedAt() != null
                    ? UtcTime.fromUtcLocalDateTime(u1.getLastRankedAt()).toEpochMilli() : null;
            Long u2LastMs = u2.getLastRankedAt() != null
                    ? UtcTime.fromUtcLocalDateTime(u2.getLastRankedAt()).toEpochMilli() : null;

            var ps1 = new Glicko2Calculator.PlayerState(u1.getRating().doubleValue(), u1.getRatingRd().doubleValue(), u1.getRatingVol().doubleValue());
            var ps2 = new Glicko2Calculator.PlayerState(u2.getRating().doubleValue(), u2.getRatingRd().doubleValue(), u2.getRatingVol().doubleValue());

            var res1 = Glicko2Calculator.updateSingleMatch(ps1, ps2, s1, confirmedAtMs, u1LastMs);
            var res2 = Glicko2Calculator.updateSingleMatch(ps2, ps1, s2, confirmedAtMs, u2LastMs);

            p1NewRating = round4(res1.newRating()).doubleValue();
            p2NewRating = round4(res2.newRating()).doubleValue();
            p1Delta = round4(res1.ratingDelta()).doubleValue();
            p2Delta = round4(res2.ratingDelta()).doubleValue();
            p1NewRev = u1.getRatingRevision() + 1L;
            p2NewRev = u2.getRatingRevision() + 1L;

            userMapper.updateAfterRankedBattle(
                    p1Id,
                    round4(res1.newRating()),
                    round4(res1.newRd()),
                    round6(res1.newVol()),
                    finishedAtUtc,
                    s1 == 1.0 ? 1 : 0,
                    expForScore(s1),
                    coinsForScore(s1)
            );
            userMapper.updateAfterRankedBattle(
                    p2Id,
                    round4(res2.newRating()),
                    round4(res2.newRd()),
                    round6(res2.newVol()),
                    finishedAtUtc,
                    s2 == 1.0 ? 1 : 0,
                    expForScore(s2),
                    coinsForScore(s2)
            );
        } else {
            // Explicit unrated AI Bot practice: NEVER touch rating/RD/vol/rating_revision, enforce daily 5-game reward cap
            LocalDate todayUtc = LocalDate.ofInstant(confirmedInstant, ZoneOffset.UTC);
            int curCount = todayUtc.equals(u1.getBotRewardDate())
                    ? (u1.getBotRewardCount() != null ? u1.getBotRewardCount() : 0)
                    : 0;
            if (curCount < DAILY_BOT_REWARD_CAP) {
                userMapper.updateAfterBotPractice(p1Id, 20L, 10L, todayUtc, curCount + 1, finishedAtUtc);
            }
        }

        battleMapper.finalizeFinished(
                row.getId(),
                reason.name(),
                confirmedAtMs,
                p1Score,
                p2Score,
                p1TimeMs,
                p2TimeMs,
                winnerId,
                round4(p1Delta),
                round4(p2Delta),
                finishedAtUtc
        );

        int defaultMinHumanMs = resolveMinHumanMs(row.getModeId());
        List<BattleConfirmedEvent.PlayerTelemetry> telemetries = new ArrayList<>(2);
        if (redisSnap != null) {
            telemetries.add(persistPlayerDetailsAndErrorbook(row.getId(), redisSnap.p1(), p2Id, finishedAtUtc, confirmedInstant, defaultMinHumanMs));
            if (!isBot && p2Id > 0L) {
                telemetries.add(persistPlayerDetailsAndErrorbook(row.getId(), redisSnap.p2(), p1Id, finishedAtUtc, confirmedInstant, defaultMinHumanMs));
            }
        }

        String eventId = UUID.randomUUID().toString();
        BattleConfirmedEvent event = new BattleConfirmedEvent(
                eventId,
                row.getId(),
                row.getRuntimeGeneration(),
                Boolean.TRUE.equals(row.getIsRated()),
                reason.name(),
                confirmedAtMs,
                p1Id,
                p1NewRating,
                Long.toUnsignedString(p1NewRev),
                p2Id,
                p2NewRating,
                Long.toUnsignedString(p2NewRev),
                telemetries
        );

        OutboxEventEntity outbox = new OutboxEventEntity();
        outbox.setEventId(eventId);
        outbox.setEventType("BATTLE_CONFIRMED");
        outbox.setAggregateId(Long.toUnsignedString(row.getId()));
        try {
            outbox.setPayloadJson(objectMapper.writeValueAsString(event));
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize BattleConfirmedEvent", e);
        }
        outbox.setStatus("PENDING");
        outbox.setRetryCount(0);
        outboxMapper.insert(outbox);

        WsMessages.GameOverPayload go = new WsMessages.GameOverPayload(
                row.getId(),
                row.getRuntimeGeneration(),
                "FINISHED",
                reason.name(),
                Boolean.TRUE.equals(row.getIsRated()),
                confirmedAtMs,
                winnerId,
                p1Score,
                p2Score,
                p1Delta,
                p2Delta,
                p1Id,
                p2Id
        );
        return new SettleResult(true, "FINISHED", reason.name(), confirmedAtMs, go);
    }

    private BattleConfirmedEvent.PlayerTelemetry persistPlayerDetailsAndErrorbook(
            long battleId,
            RoomPlayerState p,
            long opponentId,
            LocalDateTime defaultUtc,
            Instant confirmedInstant,
            int defaultMinHumanMs
    ) {
        List<Integer> solvedTimes = new ArrayList<>();
        int effectiveMinHumanMs = defaultMinHumanMs;
        for (PlayerAnswerRecord rec : p.answers()) {
            Instant ansInst = rec.answeredAtMs() > 0L ? Instant.ofEpochMilli(rec.answeredAtMs()) : confirmedInstant;
            LocalDateTime ansUtc = UtcTime.toUtcLocalDateTime(ansInst);
            answerDetailMapper.insertIgnore(
                    battleId,
                    p.userId(),
                    rec.questionIndex(),
                    rec.modeId(),
                    rec.pedagogicalFingerprint(),
                    rec.questionContent(),
                    rec.correctAnswer(),
                    clamp64(rec.lastUserAnswer()),
                    rec.correct(),
                    rec.attemptCount(),
                    rec.errorCount(),
                    rec.responseTimeMs(),
                    ansUtc
            );
            if (rec.correct()) {
                solvedTimes.add(rec.responseTimeMs());
                effectiveMinHumanMs = Math.min(effectiveMinHumanMs, resolveMinHumanMs(rec.modeId()));
            } else {
                errorbookMapper.upsertWrongAttempt(
                        p.userId(),
                        rec.modeId(),
                        rec.pedagogicalFingerprint(),
                        rec.questionContent(),
                        rec.correctAnswer(),
                        clamp64(rec.lastUserAnswer()),
                        ansUtc
                );
            }
        }
        return new BattleConfirmedEvent.PlayerTelemetry(p.userId(), opponentId, effectiveMinHumanMs, solvedTimes);
    }

    private int resolveMinHumanMs(Integer modeId) {
        if (modeId == null) return 300;
        return catalogRepo.findModeById(modeId).map(ModeSpec::minHumanMs).orElse(300);
    }

    private static long expForScore(double score) {
        if (score >= 1.0) return 50L;
        if (score >= 0.5) return 30L;
        return 15L;
    }

    private static long coinsForScore(double score) {
        if (score >= 1.0) return 30L;
        if (score >= 0.5) return 15L;
        return 5L;
    }

    private static BigDecimal round4(double v) {
        return BigDecimal.valueOf(v).setScale(4, RoundingMode.HALF_UP);
    }

    private static BigDecimal round6(double v) {
        return BigDecimal.valueOf(v).setScale(6, RoundingMode.HALF_UP);
    }

    private static String clamp64(String s) {
        if (s == null) {
            return "";
        }
        if (s.length() <= 64) {
            return s;
        }
        int end = 64;
        if (Character.isHighSurrogate(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(0, end);
    }
}
