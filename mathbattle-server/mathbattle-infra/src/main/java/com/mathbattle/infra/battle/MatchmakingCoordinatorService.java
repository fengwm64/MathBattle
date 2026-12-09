package com.mathbattle.infra.battle;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mathbattle.domain.battle.BattleRoomFsm;
import com.mathbattle.domain.battle.BattleType;
import com.mathbattle.domain.battle.RoomPlayerState;
import com.mathbattle.domain.battle.RoomSnapshot;
import com.mathbattle.domain.common.DomainException;
import com.mathbattle.domain.common.ErrorCode;
import com.mathbattle.domain.match.MatchDecision;
import com.mathbattle.domain.match.MatchTicket;
import com.mathbattle.domain.match.MatchmakingMatcher;
import com.mathbattle.domain.port.CatalogRepositoryPort;
import com.mathbattle.domain.port.MessageDeliveryPort;
import com.mathbattle.domain.port.ObjectStoragePort;
import com.mathbattle.domain.port.RuntimeMetaPort;
import com.mathbattle.domain.port.RuntimeMetaPort.RuntimeIncarnation;
import com.mathbattle.domain.port.UserRepositoryPort;
import com.mathbattle.domain.question.GeneratedQuestion;
import com.mathbattle.domain.question.ModeSpec;
import com.mathbattle.domain.question.PlaylistSpec;
import com.mathbattle.domain.question.QuestionSetAssembler;
import com.mathbattle.domain.user.ClientCapability;
import com.mathbattle.domain.user.DefaultIdentityPolicy;
import com.mathbattle.domain.user.UserProfile;
import com.mathbattle.infra.config.MathBattleProperties;
import com.mathbattle.infra.metrics.BattleMetrics;
import com.mathbattle.infra.persistence.UtcTime;
import com.mathbattle.infra.persistence.entity.BattleRecordEntity;
import com.mathbattle.infra.persistence.entity.SysRuntimeMetaEntity;
import com.mathbattle.infra.persistence.mapper.BattleRecordMapper;
import com.mathbattle.infra.persistence.mapper.SysRuntimeMetaMapper;
import com.mathbattle.protocol.ws.WsMessages;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class MatchmakingCoordinatorService {
    private static final Logger log = LoggerFactory.getLogger(MatchmakingCoordinatorService.class);
    private static final long LEASE_TTL_MS = 5_000L;

    public record AllocatedBattle(
            long battleId,
            String attemptId,
            long runtimeGeneration,
            BattleType battleType,
            int playlistId,
            int modeId,
            boolean rated,
            long p1Id,
            String p1TicketId,
            long p2Id,
            String p2TicketId,
            List<GeneratedQuestion> questions
    ) {
    }

    public record MatchCommitResult(
            boolean ok,
            boolean alreadyCommitted,
            String statusOrReason,
            String detail
    ) {
    }

    public enum PromoteStatus {
        PROMOTED,
        IDEMPOTENT_ACTIVE,
        TERMINAL_OR_STALE
    }

    private final RuntimeMetaPort runtimeMeta;
    private final UserRepositoryPort userRepo;
    private final CatalogRepositoryPort catalogRepo;
    private final QuestionSetAssembler assembler;
    private final BattleRecordMapper battleMapper;
    private final SysRuntimeMetaMapper runtimeMetaMapper;
    private final RedisSessionRegistryAdapter sessionRegistry;
    private final RedisBattleRoomAdapter roomAdapter;
    private final BattleSnapshotMapper snapshotMapper;
    private final MessageDeliveryPort deliveryPort;
    private final StringRedisTemplate redis;
    private final TransactionTemplate txTemplate;
    private final ObjectMapper objectMapper;
    private final MathBattleProperties props;
    @SuppressWarnings("rawtypes")
    private final DefaultRedisScript<List> matchJoinScript;
    @SuppressWarnings("rawtypes")
    private final DefaultRedisScript<List> matchCancelScript;
    @SuppressWarnings("rawtypes")
    private final DefaultRedisScript<List> matchLeaseRenewScript;
    @SuppressWarnings("rawtypes")
    private final DefaultRedisScript<List> matchCommitScript;
    @SuppressWarnings("rawtypes")
    private final DefaultRedisScript<List> matchReapCheckScript;
    private final DefaultRedisScript<Long> matchQueuePruneScript;

    private final MatchmakingMatcher matcher = new MatchmakingMatcher();
    private final SecureRandom secureRandom = new SecureRandom();
    private final BattleMetrics metrics;
    private final ObjectStoragePort objectStorage;

    public MatchmakingCoordinatorService(
            RuntimeMetaPort runtimeMeta,
            UserRepositoryPort userRepo,
            CatalogRepositoryPort catalogRepo,
            QuestionSetAssembler assembler,
            BattleRecordMapper battleMapper,
            SysRuntimeMetaMapper runtimeMetaMapper,
            RedisSessionRegistryAdapter sessionRegistry,
            RedisBattleRoomAdapter roomAdapter,
            BattleSnapshotMapper snapshotMapper,
            MessageDeliveryPort deliveryPort,
            ObjectStoragePort objectStorage,
            StringRedisTemplate redis,
            TransactionTemplate txTemplate,
            ObjectMapper objectMapper,
            MathBattleProperties props,
            BattleMetrics metrics,
            @Qualifier("matchJoinScript") @SuppressWarnings("rawtypes") DefaultRedisScript<List> matchJoinScript,
            @Qualifier("matchCancelScript") @SuppressWarnings("rawtypes") DefaultRedisScript<List> matchCancelScript,
            @Qualifier("matchLeaseRenewScript") @SuppressWarnings("rawtypes") DefaultRedisScript<List> matchLeaseRenewScript,
            @Qualifier("matchCommitScript") @SuppressWarnings("rawtypes") DefaultRedisScript<List> matchCommitScript,
            @Qualifier("matchReapCheckScript") @SuppressWarnings("rawtypes") DefaultRedisScript<List> matchReapCheckScript,
            @Qualifier("matchQueuePruneScript") DefaultRedisScript<Long> matchQueuePruneScript
    ) {
        this.runtimeMeta = runtimeMeta;
        this.userRepo = userRepo;
        this.catalogRepo = catalogRepo;
        this.assembler = assembler;
        this.battleMapper = battleMapper;
        this.runtimeMetaMapper = runtimeMetaMapper;
        this.sessionRegistry = sessionRegistry;
        this.roomAdapter = roomAdapter;
        this.snapshotMapper = snapshotMapper;
        this.deliveryPort = deliveryPort;
        this.objectStorage = objectStorage;
        this.redis = redis;
        this.txTemplate = txTemplate;
        this.objectMapper = objectMapper;
        this.props = props;
        this.metrics = metrics;
        this.matchJoinScript = matchJoinScript;
        this.matchCancelScript = matchCancelScript;
        this.matchLeaseRenewScript = matchLeaseRenewScript;
        this.matchCommitScript = matchCommitScript;
        this.matchReapCheckScript = matchReapCheckScript;
        this.matchQueuePruneScript = matchQueuePruneScript;
    }

    @SuppressWarnings("unchecked")
    public String joinQueue(long userId, int playlistId, String clientTicketId, String sessionGen) {
        if (clientTicketId == null || clientTicketId.isBlank()) {
            throw new DomainException(ErrorCode.BAD_REQUEST, "ticketId 不能为空");
        }
        UserProfile profile = userRepo.findById(userId)
                .orElseThrow(() -> new DomainException(ErrorCode.NOT_FOUND, "用户不存在"));
        PlaylistSpec playlist = catalogRepo.findPlaylistById(playlistId)
                .filter(PlaylistSpec::enabled)
                .orElseThrow(() -> new DomainException(ErrorCode.NOT_FOUND, "不支持或未启用的排位赛场: " + playlistId));

        RuntimeIncarnation inc = runtimeMeta.current();
        long gen = inc.runtimeGeneration();
        try {
            String reqCapsJson = objectMapper.writeValueAsString(
                    playlist.requiredCapabilities().stream().map(Enum::name).sorted().toList()
            );
            List<Object> res = redis.execute(
                    matchJoinScript,
                    List.of(
                            RedisKeys.RUNTIME_META,
                            RedisKeys.sessInfo(gen, userId),
                            RedisKeys.activeRoom(gen, userId),
                            RedisKeys.matchTicket(gen, userId),
                            RedisKeys.matchQueue(gen, playlistId)
                    ),
                    Long.toUnsignedString(gen),
                    inc.redisRunId(),
                    inc.redisReplId(),
                    Long.toUnsignedString(userId),
                    sessionGen,
                    String.valueOf(playlistId),
                    clientTicketId,
                    String.valueOf(profile.ratingState().rating()),
                    String.valueOf(profile.ratingState().ratingRd()),
                    reqCapsJson
            );
            if (res == null || res.isEmpty()) {
                throw new DomainException(ErrorCode.RECOVERING, "匹配服务暂时不可用");
            }
            String status = String.valueOf(res.get(0));
            if (!"OK".equals(status)) {
                String err = res.size() > 1 ? String.valueOf(res.get(1)) : status;
                if ("CAPABILITY_MISMATCH".equals(err)) {
                    throw new DomainException(ErrorCode.CAPABILITY_MISMATCH, "端侧能力不满足该赛场要求");
                }
                if ("STALE_SESSION".equals(err)) {
                    throw new DomainException(ErrorCode.UNAUTHORIZED, "WS 会话已过期");
                }
                if ("ALREADY_IN_ROOM".equals(err) || "ALREADY_QUEUED".equals(err)) {
                    throw new DomainException(ErrorCode.CONFLICT, err);
                }
                throw new DomainException(ErrorCode.RECOVERING, "匹配入队失败: " + err);
            }
            return String.valueOf(res.get(1));
        } catch (DomainException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("match_join failed", e);
        }
    }

    @SuppressWarnings("unchecked")
    public String cancelQueue(long userId, String sessionGen, String ticketId) {
        RuntimeIncarnation inc = runtimeMeta.current();
        long gen = inc.runtimeGeneration();
        int playlistId = 1;
        var rawTicketOpt = sessionRegistry.getMatchTicketRaw(gen, userId);
        if (rawTicketOpt.isPresent()) {
            try {
                Map<String, Object> parsed = objectMapper.readValue(rawTicketOpt.get(), new TypeReference<>() {});
                if (parsed.get("playlistId") instanceof Number n) {
                    playlistId = n.intValue();
                }
            } catch (Exception ignored) {
            }
        }
        List<Object> res = redis.execute(
                matchCancelScript,
                List.of(
                        RedisKeys.RUNTIME_META,
                        RedisKeys.sessInfo(gen, userId),
                        RedisKeys.matchTicket(gen, userId),
                        RedisKeys.matchQueue(gen, playlistId)
                ),
                Long.toUnsignedString(gen),
                inc.redisRunId(),
                inc.redisReplId(),
                Long.toUnsignedString(userId),
                sessionGen,
                ticketId != null ? ticketId : ""
        );
        if (res == null || res.isEmpty() || !"OK".equals(String.valueOf(res.get(0)))) {
            String err = (res != null && res.size() > 1) ? String.valueOf(res.get(1)) : "CANCEL_FAILED";
            if ("INCARNATION_MISMATCH".equals(err) || "META_MISMATCH".equals(err)) {
                throw new DomainException(ErrorCode.RECOVERING, "取消匹配失败: " + err);
            }
            if ("STALE_SESSION".equals(err)) {
                throw new DomainException(ErrorCode.UNAUTHORIZED, "WS 会话已过期");
            }
            throw new DomainException(ErrorCode.CONFLICT, err);
        }
        return String.valueOf(res.get(1));
    }

    @SuppressWarnings("unchecked")
    public boolean renewOrAcquireLease(RuntimeIncarnation inc, int playlistId, String leaseToken) {
        long gen = inc.runtimeGeneration();
        List<Object> res = redis.execute(
                matchLeaseRenewScript,
                List.of(RedisKeys.RUNTIME_META, RedisKeys.matchLease(gen, playlistId)),
                Long.toUnsignedString(gen),
                inc.redisRunId(),
                inc.redisReplId(),
                leaseToken,
                String.valueOf(LEASE_TTL_MS)
        );
        return res != null && !res.isEmpty() && "OK".equals(String.valueOf(res.get(0)));
    }

    public void pollAndMatchPlaylist(int playlistId, String leaseToken) {
        RuntimeIncarnation inc = runtimeMeta.current();
        if (inc.recoveryState() != RuntimeMetaPort.RecoveryState.OPEN) {
            return;
        }
        if (!renewOrAcquireLease(inc, playlistId, leaseToken)) {
            return;
        }

        long gen = inc.runtimeGeneration();
        Set<String> queuedUidStrs = redis.opsForZSet().range(RedisKeys.matchQueue(gen, playlistId), 0, 200);
        if (queuedUidStrs == null || queuedUidStrs.isEmpty()) {
            return;
        }

        List<MatchTicket> tickets = new ArrayList<>(queuedUidStrs.size());
        for (String uidStr : queuedUidStrs) {
            long uid = Long.parseUnsignedLong(uidStr);
            var rawOpt = sessionRegistry.getMatchTicketRaw(gen, uid);
            boolean keep = false;
            if (rawOpt.isPresent()) {
                int beforeSize = tickets.size();
                parseTicket(rawOpt.get(), tickets);
                if (tickets.size() > beforeSize) {
                    MatchTicket parsed = tickets.get(tickets.size() - 1);
                    if (parsed.playlistId() == playlistId) {
                        keep = true;
                    } else {
                        tickets.remove(tickets.size() - 1);
                    }
                }
            }
            if (!keep) {
                // Prune atomically in Redis so a concurrent match_join in the same playlist is never deleted
                redis.execute(
                        matchQueuePruneScript,
                        List.of(RedisKeys.matchTicket(gen, uid), RedisKeys.matchQueue(gen, playlistId)),
                        uidStr,
                        String.valueOf(playlistId)
                );
            }
        }
        if (tickets.isEmpty()) {
            return;
        }

        long nowMs = roomAdapter.readRedisTimeMs();
        List<MatchDecision> decisions = matcher.matchBatch(tickets, nowMs, Map.of());
        for (MatchDecision d : decisions) {
            if (!renewOrAcquireLease(inc, playlistId, leaseToken)) {
                return;
            }
            if (d instanceof MatchDecision.PvpPair pair) {
                executeMatchPipeline(inc, leaseToken, playlistId, BattleType.RANKED_PVP, true, pair.p1(), pair.p2());
            } else if (d instanceof MatchDecision.BotFallback bot) {
                executeMatchPipeline(inc, leaseToken, playlistId, BattleType.BOT_PRACTICE, false, bot.p1(), null);
            }
        }
    }

    public void executeMatchPipeline(
            RuntimeIncarnation inc,
            String leaseToken,
            int playlistId,
            BattleType battleType,
            boolean rated,
            MatchTicket p1Ticket,
            MatchTicket p2Ticket
    ) {
        String attemptId = UUID.randomUUID().toString();
        Set<ClientCapability> commonCaps = EnumSet.copyOf(p1Ticket.capabilities());
        if (p2Ticket != null) {
            commonCaps.retainAll(p2Ticket.capabilities());
        }
        long seed = secureRandom.nextLong();
        ModeSpec chosenMode = pickModeForPlaylist(playlistId, commonCaps, seed);
        List<GeneratedQuestion> questions = assembler.assemble(chosenMode, chosenMode.defaultQuestionCount(), seed, commonCaps);

        long p2UserId = p2Ticket != null ? p2Ticket.userId() : BattleRoomFsm.BOT_USER_ID;
        String p2TicketId = p2Ticket != null ? p2Ticket.ticketId() : "";

        long admitStartNanos = System.nanoTime();
        AllocatedBattle alloc = allocateInitBattle(
                inc.runtimeGeneration(),
                attemptId,
                battleType,
                playlistId,
                chosenMode.modeId(),
                rated,
                p1Ticket.userId(),
                p1Ticket.ticketId(),
                p2UserId,
                p2TicketId,
                questions
        );

        RoomSnapshot initialSnap = buildInitialRoomSnapshot(inc.runtimeGeneration(), alloc, p1Ticket, p2Ticket, seed);
        MatchCommitResult commitRes = commitMatchInRedis(inc, leaseToken, alloc, p1Ticket, p2Ticket, initialSnap);
        if (!commitRes.ok()) {
            reapOrphanInitBattle(inc, RedisKeys.matchLease(inc.runtimeGeneration(), playlistId),
                    leaseToken, alloc.battleId(), alloc.attemptId());
            return;
        }

        PromoteStatus promoted = promoteBattleToActive(alloc.battleId(), inc.runtimeGeneration());
        if (promoted == PromoteStatus.TERMINAL_OR_STALE) {
            return;
        }
        markRoomAdmittedAndNotify(inc, alloc.battleId(), initialSnap);
        metrics.recordMatchAdmitLatencyNanos(System.nanoTime() - admitStartNanos);
    }

    public AllocatedBattle allocateInitBattle(
            long expectedGen,
            String attemptId,
            BattleType battleType,
            int playlistId,
            int modeId,
            boolean rated,
            long p1Id,
            String p1TicketId,
            long p2Id,
            String p2TicketId,
            List<GeneratedQuestion> questions
    ) {
        String snapJson;
        try {
            snapJson = objectMapper.writeValueAsString(questions);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize QuestionSnapshot", e);
        }

        BattleRecordEntity entity = txTemplate.execute(status -> {
            SysRuntimeMetaEntity meta = runtimeMetaMapper.selectForShare();
            if (meta == null || meta.getRuntimeGeneration() != expectedGen) {
                throw new DomainException(ErrorCode.RECOVERING, "Runtime generation changed before INIT allocation");
            }
            BattleRecordEntity existing = battleMapper.selectByAttemptId(attemptId);
            if (existing != null) {
                return existing;
            }
            BattleRecordEntity rec = new BattleRecordEntity();
            rec.setAttemptId(attemptId);
            rec.setIsRated(rated);
            rec.setRuntimeGeneration(expectedGen);
            rec.setPlaylistId(playlistId);
            rec.setModeId(modeId);
            rec.setBattleType(battleType.name());
            rec.setStatus("INIT");
            rec.setPlayer1Id(p1Id);
            rec.setPlayer2Id(p2Id);
            rec.setPlayer1TicketId(p1TicketId);
            rec.setPlayer2TicketId(p2Id > 0L ? p2TicketId : null);
            rec.setPlayer1Score(0);
            rec.setPlayer2Score(0);
            rec.setPlayer1TimeMs(0);
            rec.setPlayer2TimeMs(0);
            rec.setP1RatingDelta(BigDecimal.ZERO);
            rec.setP2RatingDelta(BigDecimal.ZERO);
            rec.setQuestionSnapshotJson(snapJson);
            rec.setVersion(0);
            battleMapper.insert(rec);
            return rec;
        });

        if (entity == null || entity.getId() == null) {
            throw new IllegalStateException("Failed to allocate INIT battle");
        }
        return new AllocatedBattle(
                entity.getId(), attemptId, expectedGen, battleType, playlistId, modeId,
                rated, p1Id, p1TicketId, p2Id, p2TicketId, questions
        );
    }

    public RoomSnapshot buildInitialRoomSnapshot(
            long gen,
            AllocatedBattle alloc,
            MatchTicket p1Ticket,
            MatchTicket p2Ticket,
            long seed
    ) {
        UserProfile p1Prof = userRepo.findById(p1Ticket.userId())
                .orElseThrow(() -> new IllegalStateException("Missing P1 profile " + p1Ticket.userId()));
        String p1AvatarUrl = DefaultIdentityPolicy.resolveAvatarUrlOrSeed(
                p1Prof.avatarKey(), p1Prof.id(), objectStorage);
        RoomPlayerState p1State = new RoomPlayerState(
                p1Prof.id(), p1Prof.username(), p1AvatarUrl, p1Prof.ratingState().rating(),
                p1Ticket.ticketId(), p1Ticket.sessionGen(),
                false, 1, 0, 0, 0L, 0L, true, 0L, 0L, 0L, 0, 0L, List.of()
        );

        RoomPlayerState p2State;
        if (alloc.battleType() == BattleType.BOT_PRACTICE || p2Ticket == null) {
            p2State = new RoomPlayerState(
                    BattleRoomFsm.BOT_USER_ID,
                    BotPersonaNames.forBattleId(alloc.battleId()),
                    DefaultIdentityPolicy.avatarPathForSeed(alloc.battleId()),
                    p1Prof.ratingState().rating(),
                    "", "BOT", true, 1, 0, 0, 0L, 0L, true, 0L, 0L, 0L, 0, 0L, List.of()
            );
        } else {
            UserProfile p2Prof = userRepo.findById(p2Ticket.userId())
                    .orElseThrow(() -> new IllegalStateException("Missing P2 profile " + p2Ticket.userId()));
            String p2AvatarUrl = DefaultIdentityPolicy.resolveAvatarUrlOrSeed(
                    p2Prof.avatarKey(), p2Prof.id(), objectStorage);
            p2State = new RoomPlayerState(
                    p2Prof.id(), p2Prof.username(), p2AvatarUrl, p2Prof.ratingState().rating(),
                    p2Ticket.ticketId(), p2Ticket.sessionGen(),
                    false, 1, 0, 0, 0L, 0L, true, 0L, 0L, 0L, 0, 0L, List.of()
            );
        }

        long nowMs = roomAdapter.readRedisTimeMs();
        return BattleRoomFsm.createInitial(
                alloc.battleId(),
                alloc.attemptId(),
                gen,
                alloc.rated(),
                alloc.battleType(),
                alloc.playlistId(),
                alloc.modeId(),
                p1State,
                p2State,
                alloc.questions(),
                nowMs,
                seed
        );
    }

    @SuppressWarnings("unchecked")
    public MatchCommitResult commitMatchInRedis(
            RuntimeIncarnation inc,
            String leaseToken,
            AllocatedBattle alloc,
            MatchTicket p1Ticket,
            MatchTicket p2Ticket,
            RoomSnapshot initialSnapshot
    ) {
        try {
            long gen = inc.runtimeGeneration();
            boolean isBot = alloc.battleType() == BattleType.BOT_PRACTICE || p2Ticket == null;
            int maxRooms = (props.workers() != null && props.workers().maxActiveRooms() > 0)
                    ? props.workers().maxActiveRooms() : 5000;
            String stateJson = objectMapper.writeValueAsString(initialSnapshot);
            String readyMember = initialSnapshot.activeTimerMembers().get(
                    com.mathbattle.domain.battle.TimerType.READY_TIMEOUT.name());
            String noop = RedisKeys.noop(gen);

            List<Object> res = redis.execute(
                    matchCommitScript,
                    List.of(
                            RedisKeys.RUNTIME_META,
                            RedisKeys.matchLease(gen, alloc.playlistId()),
                            RedisKeys.matchReceipt(gen, alloc.attemptId()),
                            RedisKeys.activeRoomSet(gen),
                            RedisKeys.roomHash(gen, alloc.battleId()),
                            RedisKeys.timers(gen),
                            RedisKeys.matchTicket(gen, p1Ticket.userId()),
                            RedisKeys.ticketBattle(gen, p1Ticket.ticketId()),
                            RedisKeys.activeRoom(gen, p1Ticket.userId()),
                            RedisKeys.sessInfo(gen, p1Ticket.userId()),
                            RedisKeys.matchQueue(gen, alloc.playlistId()),
                            isBot ? noop : RedisKeys.matchTicket(gen, p2Ticket.userId()),
                            isBot ? noop : RedisKeys.ticketBattle(gen, p2Ticket.ticketId()),
                            isBot ? noop : RedisKeys.activeRoom(gen, p2Ticket.userId()),
                            isBot ? noop : RedisKeys.sessInfo(gen, p2Ticket.userId())
                    ),
                    Long.toUnsignedString(gen),
                    inc.redisRunId(),
                    inc.redisReplId(),
                    leaseToken,
                    Long.toUnsignedString(alloc.battleId()),
                    alloc.attemptId(),
                    String.valueOf(maxRooms),
                    isBot ? "1" : "0",
                    Long.toUnsignedString(p1Ticket.userId()),
                    p1Ticket.ticketId(),
                    p1Ticket.sessionGen(),
                    p1Ticket.capabilityRev(),
                    isBot ? "0" : Long.toUnsignedString(p2Ticket.userId()),
                    isBot ? "" : p2Ticket.ticketId(),
                    isBot ? "" : p2Ticket.sessionGen(),
                    isBot ? "" : p2Ticket.capabilityRev(),
                    readyMember,
                    String.valueOf(initialSnapshot.readyDeadlineMs()),
                    stateJson
            );
            if (res == null || res.isEmpty()) {
                return new MatchCommitResult(false, false, "EMPTY_REPLY", "");
            }
            String status = String.valueOf(res.get(0));
            String detail = res.size() > 1 && res.get(1) != null ? String.valueOf(res.get(1)) : "";
            if ("COMMITTED".equals(status)) {
                return new MatchCommitResult(true, false, status, detail);
            }
            if ("ALREADY_COMMITTED".equals(status)) {
                return new MatchCommitResult(true, true, status, detail);
            }
            String third = res.size() > 2 && res.get(2) != null ? String.valueOf(res.get(2)) : "";
            return new MatchCommitResult(false, false, detail, third);
        } catch (Exception e) {
            throw new IllegalStateException("match_commit failed", e);
        }
    }

    public PromoteStatus promoteBattleToActive(long battleId, long expectedGen) {
        PromoteStatus res = txTemplate.execute(status -> {
            SysRuntimeMetaEntity meta = runtimeMetaMapper.selectForShare();
            if (meta == null || meta.getRuntimeGeneration() != expectedGen) {
                return PromoteStatus.TERMINAL_OR_STALE;
            }
            BattleRecordEntity row = battleMapper.selectByIdForUpdate(battleId);
            if (row == null || !expectedGenEquals(row.getRuntimeGeneration(), expectedGen)) {
                return PromoteStatus.TERMINAL_OR_STALE;
            }
            if ("INIT".equals(row.getStatus())) {
                long nowMs = battleMapper.selectUtcNowMs();
                int updated = battleMapper.promoteInitToActive(
                        battleId, expectedGen, UtcTime.toUtcLocalDateTime(Instant.ofEpochMilli(nowMs))
                );
                return updated == 1 ? PromoteStatus.PROMOTED : PromoteStatus.TERMINAL_OR_STALE;
            }
            if ("ACTIVE".equals(row.getStatus())) {
                // Same-generation idempotent retry (e.g., lost commit reply)
                return PromoteStatus.IDEMPOTENT_ACTIVE;
            }
            return PromoteStatus.TERMINAL_OR_STALE;
        });
        return res != null ? res : PromoteStatus.TERMINAL_OR_STALE;
    }

    public boolean markRoomAdmittedAndNotify(RuntimeIncarnation inc, long battleId, RoomSnapshot snapshot) {
        var admitRes = roomAdapter.markAdmitted(inc, battleId);
        if (!admitRes.allowDelivery()) {
            log.info("Suppressed stale MATCH_FOUND for battleId={} reason={}", battleId, admitRes.phaseOrReason());
            return false;
        }
        long nowMs = roomAdapter.readRedisTimeMs();
        RoomPlayerState p1 = snapshot.p1();
        RoomPlayerState p2 = snapshot.p2();

        String p1MatchFound = snapshotMapper.serializeEnvelope(
                WsMessages.WsMessageType.MATCH_FOUND,
                battleId,
                snapshot.runtimeGeneration(),
                snapshot.roomVersion(),
                null,
                nowMs,
                new WsMessages.MatchFoundPayload(
                        battleId, snapshot.runtimeGeneration(), snapshot.battleType().name(),
                        snapshot.rated(), p2.username(), p2.avatarUrl(), p2.rating(), true
                )
        );
        deliveryPort.sendToUser(p1.userId(), p1MatchFound);

        String p1Snap = snapshotMapper.serializeEnvelope(
                WsMessages.WsMessageType.ROOM_STATE_SNAPSHOT,
                battleId, snapshot.runtimeGeneration(), snapshot.roomVersion(),
                null, nowMs,
                snapshotMapper.toViewerSnapshot(snapshot, p1.userId(), nowMs)
        );
        deliveryPort.sendToUser(p1.userId(), p1Snap);

        if (p2.userId() > 0L) {
            String p2MatchFound = snapshotMapper.serializeEnvelope(
                    WsMessages.WsMessageType.MATCH_FOUND,
                    battleId,
                    snapshot.runtimeGeneration(),
                    snapshot.roomVersion(),
                    null,
                    nowMs,
                    new WsMessages.MatchFoundPayload(
                            battleId, snapshot.runtimeGeneration(), snapshot.battleType().name(),
                            snapshot.rated(), p1.username(), p1.avatarUrl(), p1.rating(), true
                    )
            );
            deliveryPort.sendToUser(p2.userId(), p2MatchFound);

            String p2Snap = snapshotMapper.serializeEnvelope(
                    WsMessages.WsMessageType.ROOM_STATE_SNAPSHOT,
                    battleId, snapshot.runtimeGeneration(), snapshot.roomVersion(),
                    null, nowMs,
                    snapshotMapper.toViewerSnapshot(snapshot, p2.userId(), nowMs)
            );
            deliveryPort.sendToUser(p2.userId(), p2Snap);
        }
        return true;
    }

    @SuppressWarnings("unchecked")
    public String reapOrphanInitBattle(
            RuntimeIncarnation inc,
            String leaseKey,
            String expectedLeaseToken,
            long battleId,
            String attemptId
    ) {
        long gen = inc.runtimeGeneration();
        List<Object> res = redis.execute(
                matchReapCheckScript,
                List.of(RedisKeys.RUNTIME_META, leaseKey, RedisKeys.matchReceipt(gen, attemptId)),
                Long.toUnsignedString(gen),
                inc.redisRunId(),
                inc.redisReplId(),
                expectedLeaseToken
        );
        if (res == null || res.isEmpty()) {
            return "EMPTY_REPLY";
        }
        String checkStatus = String.valueOf(res.get(0));
        if (!"PROVABLY_UNCOMMITTED".equals(checkStatus)) {
            return checkStatus;
        }

        txTemplate.executeWithoutResult(tx -> {
            SysRuntimeMetaEntity meta = runtimeMetaMapper.selectForShare();
            if (meta == null || meta.getRuntimeGeneration() != gen) {
                return;
            }
            BattleRecordEntity row = battleMapper.selectByIdForUpdate(battleId);
            if (row != null && "INIT".equals(row.getStatus()) && expectedGenEquals(row.getRuntimeGeneration(), gen)) {
                long nowMs = battleMapper.selectUtcNowMs();
                battleMapper.finalizeAborted(battleId, "COMMIT_ABORTED", null,
                        UtcTime.toUtcLocalDateTime(Instant.ofEpochMilli(nowMs)));
            }
        });
        return "PROVABLY_UNCOMMITTED";
    }

    public ModeSpec pickModeForPlaylist(int playlistId, Set<ClientCapability> commonCaps, long seed) {
        PlaylistSpec pl = catalogRepo.findPlaylistById(playlistId)
                .orElseThrow(() -> new DomainException(ErrorCode.NOT_FOUND, "赛场不存在: " + playlistId));
        List<ModeSpec> compatible = new ArrayList<>();
        for (int modeId : pl.modeIds()) {
            catalogRepo.findModeById(modeId)
                    .filter(ModeSpec::enabled)
                    .filter(m -> commonCaps.containsAll(m.requiredCapabilities()))
                    .ifPresent(compatible::add);
        }
        if (compatible.isEmpty()) {
            throw new DomainException(ErrorCode.CAPABILITY_MISMATCH, "无双方共同支持的题型");
        }
        int idx = (int) Math.floorMod(seed, compatible.size());
        return compatible.get(idx);
    }

    private void parseTicket(String rawJson, List<MatchTicket> out) {
        try {
            Map<String, Object> map = objectMapper.readValue(rawJson, new TypeReference<>() {});
            long uid = Long.parseUnsignedLong(String.valueOf(map.get("userId")));
            String tid = String.valueOf(map.get("ticketId"));
            int plId = ((Number) map.get("playlistId")).intValue();
            double rating = ((Number) map.get("rating")).doubleValue();
            double rd = ((Number) map.get("rd")).doubleValue();
            long enqueuedAt = ((Number) map.get("enqueuedAtMs")).longValue();
            String sessGen = String.valueOf(map.get("sessionGen"));
            String capRev = String.valueOf(map.get("capabilityRev"));
            List<String> rawCaps = objectMapper.convertValue(map.get("capabilities"), new TypeReference<>() {});
            Set<ClientCapability> caps = rawCaps.stream().map(ClientCapability::valueOf).collect(Collectors.toUnmodifiableSet());
            out.add(new MatchTicket(uid, tid, plId, rating, rd, enqueuedAt, sessGen, capRev, caps));
        } catch (Exception e) {
            log.warn("Skipped malformed ticket JSON: {}", rawJson, e);
        }
    }

    private static boolean expectedGenEquals(Long rowGen, long expected) {
        return rowGen != null && rowGen == expected;
    }
}
