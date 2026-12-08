package com.mathbattle.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mathbattle.domain.battle.BattleType;
import com.mathbattle.domain.battle.RoomPhase;
import com.mathbattle.domain.battle.RoomSnapshot;
import com.mathbattle.domain.battle.TimerType;
import com.mathbattle.domain.common.DomainException;
import com.mathbattle.domain.common.ErrorCode;
import com.mathbattle.domain.match.MatchTicket;
import com.mathbattle.domain.port.BattleHistoryPort;
import com.mathbattle.domain.port.CatalogRepositoryPort;
import com.mathbattle.domain.port.RuntimeMetaPort;
import com.mathbattle.domain.port.UserRepositoryPort;
import com.mathbattle.domain.question.GeneratedQuestion;
import com.mathbattle.domain.question.ModeSpec;
import com.mathbattle.domain.question.QuestionSetAssembler;
import com.mathbattle.domain.user.ClientCapability;
import com.mathbattle.domain.user.UserProfile;
import com.mathbattle.infra.battle.BattleRoomCommandService;
import com.mathbattle.infra.battle.BattleSnapshotMapper;
import com.mathbattle.infra.battle.MatchmakingCoordinatorService;
import com.mathbattle.infra.battle.MatchmakingCoordinatorService.AllocatedBattle;
import com.mathbattle.infra.battle.MatchmakingCoordinatorService.PromoteStatus;
import com.mathbattle.infra.battle.RedisBattleRoomAdapter;
import com.mathbattle.infra.battle.RedisKeys;
import com.mathbattle.infra.battle.RedisSessionRegistryAdapter;
import com.mathbattle.infra.kafka.OutboxRelayService;
import com.mathbattle.infra.persistence.entity.BattleRecordEntity;
import com.mathbattle.infra.persistence.mapper.BattleRecordMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"mathbattle.workers.enabled=false", "mathbattle.ws.enabled=false"}
)
@EnabledIfEnvironmentVariable(named = "RUN_LIVE_TESTS", matches = "true")
class BattleSettlementAndKafkaLiveTest {

    @Autowired private RuntimeMetaPort runtimeMeta;
    @Autowired private UserRepositoryPort userRepo;
    @Autowired private CatalogRepositoryPort catalogRepo;
    @Autowired private QuestionSetAssembler assembler;
    @Autowired private RedisSessionRegistryAdapter sessionRegistry;
    @Autowired private RedisBattleRoomAdapter roomAdapter;
    @Autowired private MatchmakingCoordinatorService matchmaking;
    @Autowired private BattleRoomCommandService commandService;
    @Autowired private BattleSnapshotMapper snapshotMapper;
    @Autowired private OutboxRelayService outboxRelayService;
    @Autowired private BattleHistoryPort historyPort;
    @Autowired private BattleRecordMapper battleMapper;
    @Autowired private StringRedisTemplate redis;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ObjectMapper objectMapper;

    private final List<Long> createdUsers = new ArrayList<>();
    private final List<Long> createdBattles = new ArrayList<>();
    private final Set<String> createdTickets = new HashSet<>();
    private final Set<String> createdAttempts = new HashSet<>();
    private final Set<String> extraRedisKeys = new HashSet<>();

    @BeforeEach
    void clearAnyResidualMatchLease() {
        long gen = runtimeMeta.current().runtimeGeneration();
        for (int pl = 1; pl <= 5; pl++) {
            redis.delete(RedisKeys.matchLease(gen, pl));
        }
    }

    @AfterEach
    void cleanupAll() {
        long gen = runtimeMeta.current().runtimeGeneration();
        for (Long bid : createdBattles) {
            jdbcTemplate.update("DELETE FROM battle_answer_detail WHERE battle_id = ?", bid);
            jdbcTemplate.update("DELETE FROM anti_cheat_log WHERE battle_id = ?", bid);
            jdbcTemplate.update("DELETE FROM outbox_event WHERE aggregate_id = ?", String.valueOf(bid));
            jdbcTemplate.update("DELETE FROM battle_record WHERE id = ?", bid);
            redis.delete(List.of(RedisKeys.roomHash(gen, bid), RedisKeys.roomAck(gen, bid)));
            redis.opsForSet().remove(RedisKeys.activeRoomSet(gen), String.valueOf(bid));
            redis.opsForZSet().remove(RedisKeys.settlementPending(gen), String.valueOf(bid));
        }
        for (String tid : createdTickets) {
            redis.delete(RedisKeys.ticketBattle(gen, tid));
        }
        for (String aid : createdAttempts) {
            redis.delete(RedisKeys.matchReceipt(gen, aid));
        }
        for (Long uid : createdUsers) {
            jdbcTemplate.update("DELETE FROM user_errorbook WHERE user_id = ?", uid);
            jdbcTemplate.update("DELETE FROM sys_user WHERE id = ?", uid);
            redis.delete(List.of(
                    RedisKeys.sessInfo(gen, uid),
                    RedisKeys.activeRoom(gen, uid),
                    RedisKeys.matchTicket(gen, uid)
            ));
            redis.opsForZSet().remove("mb:lb:global:rating", String.valueOf(uid));
            redis.opsForHash().delete("mb:lb:global:rev", String.valueOf(uid));
        }
        if (!extraRedisKeys.isEmpty()) {
            redis.delete(extraRedisKeys);
        }
        createdUsers.clear();
        createdBattles.clear();
        createdTickets.clear();
        createdAttempts.clear();
        extraRedisKeys.clear();
    }

    private UserProfile newUser(String tag) {
        UserProfile p = userRepo.createUser("mock:kfk:" + tag + ":" + UUID.randomUUID(), "Kfk_" + tag, 1);
        createdUsers.add(p.id());
        return p;
    }

    private void waitUntilRedisTimeReaches(long targetMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 10_000L;
        while (roomAdapter.readRedisTimeMs() < targetMs) {
            if (System.currentTimeMillis() > deadline) {
                fail("Timed out waiting for Redis TIME >= " + targetMs);
            }
            Thread.sleep(100);
        }
    }

    @Test
    void fullRankedPvpSettlementOutboxAndKafkaConsumers() throws Exception {
        var inc = runtimeMeta.current();
        long gen = inc.runtimeGeneration();
        UserProfile p1 = newUser("P1");
        UserProfile p2 = newUser("P2");

        var b1 = sessionRegistry.bindSession(inc, p1.id(), "n-test", "c1-" + UUID.randomUUID(), Set.of(ClientCapability.HANDWRITING_17));
        var b2 = sessionRegistry.bindSession(inc, p2.id(), "n-test", "c2-" + UUID.randomUUID(), Set.of(ClientCapability.HANDWRITING_17));

        String t1 = "tk-p1-" + UUID.randomUUID();
        String t2 = "tk-p2-" + UUID.randomUUID();
        createdTickets.add(t1);
        createdTickets.add(t2);
        MatchTicket mt1 = objectMapper.readValue(matchmaking.joinQueue(p1.id(), 1, t1, b1.sessionGen()), MatchTicket.class);
        MatchTicket mt2 = objectMapper.readValue(matchmaking.joinQueue(p2.id(), 1, t2, b2.sessionGen()), MatchTicket.class);

        String leaseTok = "lk-" + UUID.randomUUID();
        String leaseKey = RedisKeys.matchLease(gen, 1);
        extraRedisKeys.add(leaseKey);
        assertTrue(matchmaking.renewOrAcquireLease(inc, 1, leaseTok));

        String attemptId = UUID.randomUUID().toString();
        createdAttempts.add(attemptId);
        ModeSpec mode = catalogRepo.findModeById(3).orElseThrow(); // 5-within add/sub (minHumanMs = 250)
        List<GeneratedQuestion> qs = assembler.assemble(mode, 5, 777L, Set.of(ClientCapability.HANDWRITING_17));

        AllocatedBattle alloc = matchmaking.allocateInitBattle(
                gen, attemptId, BattleType.RANKED_PVP, 1, 3, true, p1.id(), t1, p2.id(), t2, qs
        );
        createdBattles.add(alloc.battleId());
        RoomSnapshot initSnap = matchmaking.buildInitialRoomSnapshot(gen, alloc, mt1, mt2, 888L);

        assertTrue(matchmaking.commitMatchInRedis(inc, leaseTok, alloc, mt1, mt2, initSnap).ok());
        assertEquals(PromoteStatus.PROMOTED, matchmaking.promoteBattleToActive(alloc.battleId(), gen));
        assertTrue(matchmaking.markRoomAdmittedAndNotify(inc, alloc.battleId(), initSnap));

        assertTrue(commandService.processMarkReady(p1.id(), mt1.sessionGen(), alloc.battleId()));
        assertTrue(commandService.processMarkReady(p2.id(), mt2.sessionGen(), alloc.battleId()));
        long cdEnd = roomAdapter.loadRoom(gen, alloc.battleId()).orElseThrow().snapshot().countdownEndMs();
        waitUntilRedisTimeReaches(cdEnd);
        String cdMember = roomAdapter.loadRoom(gen, alloc.battleId()).orElseThrow()
                .snapshot().activeTimerMembers().get(TimerType.COUNTDOWN_END.name());
        assertTrue(commandService.processTimerMember(cdMember));

        RoomSnapshot playing = roomAdapter.loadRoom(gen, alloc.battleId()).orElseThrow().snapshot();
        assertEquals(RoomPhase.PLAYING, playing.phase());
        String snapJson = objectMapper.writeValueAsString(
                snapshotMapper.toViewerSnapshot(playing, p1.id(), roomAdapter.readRedisTimeMs()));
        assertFalse(snapJson.contains("correctAnswer"), "Viewer snapshot MUST NOT contain correctAnswer");

        // P2 answers Q1 wrong and stops -> verified in user_errorbook
        String p2Wrong = "9999";
        var p2Res = commandService.processSubmitAnswer(p2.id(), mt2.sessionGen(), alloc.battleId(),
                "p2-q1-wrong", 1, p2Wrong);
        assertTrue(p2Res.committed());
        assertFalse(p2Res.ack().correct());

        // P2 replays exact same actionId -> idempotentReplay == true
        var p2Replay = commandService.processSubmitAnswer(p2.id(), mt2.sessionGen(), alloc.battleId(),
                "p2-q1-wrong", 1, p2Wrong);
        assertTrue(p2Replay.idempotentReplay());

        // P2 reuses actionId with DIFFERENT answer -> 409 CONFLICT
        DomainException conflictEx = assertThrows(DomainException.class, () ->
                commandService.processSubmitAnswer(p2.id(), mt2.sessionGen(), alloc.battleId(),
                        "p2-q1-wrong", 1, "8888"));
        assertEquals(ErrorCode.CONFLICT, conflictEx.errorCode());

        // P1 solves all 5 questions quickly (< minHumanMs 250ms) -> settlement + SUPERHUMAN_SPEED telemetry
        for (GeneratedQuestion q : qs) {
            var p1Sub = commandService.processSubmitAnswer(p1.id(), mt1.sessionGen(), alloc.battleId(),
                    "p1-solve-" + q.questionIndex(), q.questionIndex(), q.correctAnswer());
            assertTrue(p1Sub.committed());
            assertTrue(p1Sub.ack().correct());
        }

        BattleRecordEntity settledRow = battleMapper.selectById(alloc.battleId());
        assertEquals("FINISHED", settledRow.getStatus());
        assertNotNull(settledRow.getConfirmedAtMs());
        assertEquals(p1.id(), settledRow.getWinnerId());

        UserProfile u1After = userRepo.findById(p1.id()).orElseThrow();
        UserProfile u2After = userRepo.findById(p2.id()).orElseThrow();
        assertEquals(1L, u1After.ratingState().ratingRevision());
        assertEquals(1L, u2After.ratingState().ratingRevision());
        assertTrue(u1After.ratingState().rating() > 1500.0);
        assertTrue(u2After.ratingState().rating() < 1500.0);

        Integer detailCnt = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM battle_answer_detail WHERE battle_id = ?", Integer.class, alloc.battleId());
        assertEquals(6, detailCnt);

        Integer p2ErrCnt = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM user_errorbook WHERE user_id = ?", Integer.class, p2.id());
        assertEquals(1, p2ErrCnt);

        Integer pendingOutbox = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_event WHERE aggregate_id = ? AND status = 'PENDING'",
                Integer.class, String.valueOf(alloc.battleId()));
        assertEquals(1, pendingOutbox);

        int published = outboxRelayService.publishBatchOnce();
        assertTrue(published >= 1);
        String outboxStatus = jdbcTemplate.queryForObject(
                "SELECT status FROM outbox_event WHERE aggregate_id = ?", String.class, String.valueOf(alloc.battleId()));
        assertEquals("PUBLISHED", outboxStatus);

        // Poll up to 15s for real Kafka consumers (cg-leaderboard-projection & cg-anticheat-telemetry)
        long pollDeadline = System.currentTimeMillis() + 15_000L;
        boolean lbUpdated = false;
        boolean antiCheatInserted = false;
        while (System.currentTimeMillis() < pollDeadline) {
            Object r1 = redis.opsForHash().get("mb:lb:global:rev", String.valueOf(p1.id()));
            Object r2 = redis.opsForHash().get("mb:lb:global:rev", String.valueOf(p2.id()));
            if ("1".equals(String.valueOf(r1)) && "1".equals(String.valueOf(r2))) {
                lbUpdated = true;
            }
            Integer acCnt = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM anti_cheat_log WHERE battle_id = ? AND user_id = ? AND rule_code = 'SUPERHUMAN_SPEED'",
                    Integer.class, alloc.battleId(), p1.id());
            if (acCnt != null && acCnt >= 1) {
                antiCheatInserted = true;
            }
            if (lbUpdated && antiCheatInserted) {
                break;
            }
            Thread.sleep(250);
        }
        assertTrue(lbUpdated, "Kafka LeaderboardProjectionConsumer should update mb:lb:global:rev for both players");
        assertTrue(antiCheatInserted, "Kafka AntiCheatTelemetryConsumer should record SUPERHUMAN_SPEED");
    }

    @Test
    void fullBotPracticeUnratedAndBotWinHistoryShowsLose() throws Exception {
        var inc = runtimeMeta.current();
        long gen = inc.runtimeGeneration();
        UserProfile p1 = newUser("BOT_P1");
        var b1 = sessionRegistry.bindSession(inc, p1.id(), "n-test", "cb-" + UUID.randomUUID(), Set.of(ClientCapability.HANDWRITING_17));

        String t1 = "tk-bot-" + UUID.randomUUID();
        createdTickets.add(t1);
        MatchTicket mt1 = objectMapper.readValue(matchmaking.joinQueue(p1.id(), 1, t1, b1.sessionGen()), MatchTicket.class);

        String leaseTok = "lbot-" + UUID.randomUUID();
        String leaseKey = RedisKeys.matchLease(gen, 1);
        extraRedisKeys.add(leaseKey);
        assertTrue(matchmaking.renewOrAcquireLease(inc, 1, leaseTok));

        String attemptId = UUID.randomUUID().toString();
        createdAttempts.add(attemptId);
        ModeSpec mode = catalogRepo.findModeById(3).orElseThrow();
        // Use 2 questions so real Redis timer progression completes quickly
        List<GeneratedQuestion> qs = assembler.assemble(mode, 2, 321L, Set.of(ClientCapability.HANDWRITING_17));

        AllocatedBattle alloc = matchmaking.allocateInitBattle(
                gen, attemptId, BattleType.BOT_PRACTICE, 1, 3, false, p1.id(), t1, 0L, "", qs
        );
        createdBattles.add(alloc.battleId());
        RoomSnapshot initSnap = matchmaking.buildInitialRoomSnapshot(gen, alloc, mt1, null, 555L);

        assertTrue(matchmaking.commitMatchInRedis(inc, leaseTok, alloc, mt1, null, initSnap).ok());
        assertEquals(PromoteStatus.PROMOTED, matchmaking.promoteBattleToActive(alloc.battleId(), gen));
        assertTrue(matchmaking.markRoomAdmittedAndNotify(inc, alloc.battleId(), initSnap));

        // Bot is auto-ready, so single MarkReady enters COUNTDOWN immediately
        assertTrue(commandService.processMarkReady(p1.id(), mt1.sessionGen(), alloc.battleId()));
        long cdEnd = roomAdapter.loadRoom(gen, alloc.battleId()).orElseThrow().snapshot().countdownEndMs();
        waitUntilRedisTimeReaches(cdEnd);
        String cdMember = roomAdapter.loadRoom(gen, alloc.battleId()).orElseThrow()
                .snapshot().activeTimerMembers().get(TimerType.COUNTDOWN_END.name());
        assertTrue(commandService.processTimerMember(cdMember));

        // Let Bot solve both questions cleanly via real BOT_ACTION timer events
        for (int step = 1; step <= 2; step++) {
            RoomSnapshot cur = roomAdapter.loadRoom(gen, alloc.battleId()).orElseThrow().snapshot();
            long botDue = cur.botNextActionMs();
            assertTrue(botDue > 0L);
            waitUntilRedisTimeReaches(botDue);
            String botMember = cur.activeTimerMembers().get(TimerType.BOT_ACTION.name());
            assertTrue(commandService.processTimerMember(botMember));
        }

        BattleRecordEntity row = battleMapper.selectById(alloc.battleId());
        assertEquals("FINISHED", row.getStatus());
        assertEquals(0L, row.getWinnerId());
        assertFalse(row.getIsRated());

        // Rating and rating_revision MUST remain untouched on BOT_PRACTICE
        UserProfile after = userRepo.findById(p1.id()).orElseThrow();
        assertEquals(1500.0, after.ratingState().rating(), 1e-6);
        assertEquals(350.0, after.ratingState().ratingRd(), 1e-6);
        assertEquals(0L, after.ratingState().ratingRevision());
        assertEquals(1, after.botRewardCount());

        // Battle history MUST report "LOSE" (never "DRAW") when winner_id == 0L!
        var history = historyPort.findUserHistory(p1.id(), 1, 10);
        assertEquals(1, history.total());
        assertEquals(1, history.items().size());
        var item = history.items().get(0);
        assertEquals("LOSE", item.result());
        assertEquals(0L, item.opponentId());

        outboxRelayService.publishBatchOnce();
    }
}
