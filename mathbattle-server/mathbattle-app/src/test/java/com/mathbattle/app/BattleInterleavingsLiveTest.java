package com.mathbattle.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mathbattle.domain.battle.BattleRoomFsm;
import com.mathbattle.domain.battle.BattleType;
import com.mathbattle.domain.battle.RoomPhase;
import com.mathbattle.domain.battle.RoomSnapshot;
import com.mathbattle.domain.battle.TimerType;
import com.mathbattle.domain.common.DomainException;
import com.mathbattle.domain.common.ErrorCode;
import com.mathbattle.domain.match.MatchTicket;
import com.mathbattle.domain.port.CatalogRepositoryPort;
import com.mathbattle.domain.port.RuntimeMetaPort;
import com.mathbattle.domain.port.UserRepositoryPort;
import com.mathbattle.domain.question.GeneratedQuestion;
import com.mathbattle.domain.question.ModeSpec;
import com.mathbattle.domain.question.QuestionSetAssembler;
import com.mathbattle.domain.user.ClientCapability;
import com.mathbattle.domain.user.UserProfile;
import com.mathbattle.infra.battle.BattleActiveQueryService;
import com.mathbattle.infra.battle.BattleRoomCommandService;
import com.mathbattle.infra.battle.BattleSettlementService;
import com.mathbattle.infra.battle.MatchmakingCoordinatorService;
import com.mathbattle.infra.battle.MatchmakingCoordinatorService.AllocatedBattle;
import com.mathbattle.infra.battle.MatchmakingCoordinatorService.PromoteStatus;
import com.mathbattle.infra.battle.RedisBattleRoomAdapter;
import com.mathbattle.infra.battle.RedisKeys;
import com.mathbattle.infra.battle.RedisSessionRegistryAdapter;
import com.mathbattle.infra.persistence.entity.BattleRecordEntity;
import com.mathbattle.infra.persistence.mapper.BattleRecordMapper;
import com.mathbattle.protocol.rest.BattleActiveDtos.ActiveBattleResponse;
import com.mathbattle.protocol.rest.BattleActiveDtos.ActiveBattleState;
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
class BattleInterleavingsLiveTest {

    @Autowired private RuntimeMetaPort runtimeMeta;
    @Autowired private UserRepositoryPort userRepo;
    @Autowired private CatalogRepositoryPort catalogRepo;
    @Autowired private QuestionSetAssembler assembler;
    @Autowired private RedisSessionRegistryAdapter sessionRegistry;
    @Autowired private RedisBattleRoomAdapter roomAdapter;
    @Autowired private MatchmakingCoordinatorService matchmaking;
    @Autowired private BattleRoomCommandService commandService;
    @Autowired private BattleSettlementService settlementService;
    @Autowired private BattleActiveQueryService activeQueryService;
    @Autowired private BattleRecordMapper battleMapper;
    @Autowired private StringRedisTemplate redis;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ObjectMapper objectMapper;

    private final List<Long> createdUsers = new ArrayList<>();
    private final List<Long> createdBattles = new ArrayList<>();
    private final Set<String> createdTickets = new HashSet<>();
    private final Set<String> createdAttempts = new HashSet<>();
    private final Set<String> extraRedisKeys = new HashSet<>();
    private final String coordLeaseToken = "itl-lease-" + UUID.randomUUID();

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
            for (int pl = 1; pl <= 5; pl++) {
                redis.opsForZSet().remove(RedisKeys.matchQueue(gen, pl), String.valueOf(uid));
            }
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
        UserProfile p = userRepo.createUser("mock:itl:" + tag + ":" + UUID.randomUUID(), "Test_" + tag, 1);
        createdUsers.add(p.id());
        return p;
    }

    private MatchTicket bindAndEnqueue(UserProfile u, int playlistId, String ticketId, Set<ClientCapability> caps) throws Exception {
        var inc = runtimeMeta.current();
        var bind = sessionRegistry.bindSession(inc, u.id(), "node-test", "conn-" + UUID.randomUUID(), caps);
        assertTrue(bind.ok(), "bindSession failed: " + bind.errorReason());
        String ticketJson = matchmaking.joinQueue(u.id(), playlistId, ticketId, bind.sessionGen());
        createdTickets.add(ticketId);
        return objectMapper.readValue(ticketJson, MatchTicket.class);
    }

    private record PreparedMatch(
            RuntimeMetaPort.RuntimeIncarnation inc,
            String leaseToken,
            AllocatedBattle alloc,
            MatchTicket p1Ticket,
            MatchTicket p2Ticket,
            RoomSnapshot initialSnap
    ) {
    }

    private PreparedMatch allocateAndReadyCommit(UserProfile p1, UserProfile p2, String t1, String t2) throws Exception {
        var inc = runtimeMeta.current();
        MatchTicket mt1 = bindAndEnqueue(p1, 1, t1, Set.of(ClientCapability.HANDWRITING_17));
        MatchTicket mt2 = bindAndEnqueue(p2, 1, t2, Set.of(ClientCapability.HANDWRITING_17));
        String leaseToken = coordLeaseToken;
        String leaseKey = RedisKeys.matchLease(inc.runtimeGeneration(), 1);
        extraRedisKeys.add(leaseKey);
        assertTrue(matchmaking.renewOrAcquireLease(inc, 1, leaseToken));

        String attemptId = UUID.randomUUID().toString();
        createdAttempts.add(attemptId);
        ModeSpec mode = catalogRepo.findModeById(1).orElseThrow();
        List<GeneratedQuestion> qs = assembler.assemble(mode, 5, 123L, Set.of(ClientCapability.HANDWRITING_17));

        AllocatedBattle alloc = matchmaking.allocateInitBattle(
                inc.runtimeGeneration(), attemptId, BattleType.RANKED_PVP, 1, 1, true,
                p1.id(), t1, p2.id(), t2, qs
        );
        createdBattles.add(alloc.battleId());
        RoomSnapshot snap = matchmaking.buildInitialRoomSnapshot(inc.runtimeGeneration(), alloc, mt1, mt2, 42L);
        return new PreparedMatch(inc, leaseToken, alloc, mt1, mt2, snap);
    }

    @Test
    void forcedInterleavingA_step1MissThenActiveAdmittedReturnsActiveRoom() throws Exception {
        UserProfile p1 = newUser("A1");
        UserProfile p2 = newUser("A2");
        String t1 = "tk-A-" + UUID.randomUUID();
        String t2 = "tk-A2-" + UUID.randomUUID();
        PreparedMatch pm = allocateAndReadyCommit(p1, p2, t1, t2);
        // Before hook: row is only INIT in MySQL and tickets still in queue -> Step 1 returns null!

        ActiveBattleResponse res = activeQueryService.queryActiveState(p1.id(), t1, () -> {
            var cr = matchmaking.commitMatchInRedis(pm.inc(), pm.leaseToken(), pm.alloc(), pm.p1Ticket(), pm.p2Ticket(), pm.initialSnap());
            assertTrue(cr.ok(), cr.statusOrReason());
            assertEquals(PromoteStatus.PROMOTED, matchmaking.promoteBattleToActive(pm.alloc().battleId(), pm.inc().runtimeGeneration()));
            assertTrue(matchmaking.markRoomAdmittedAndNotify(pm.inc(), pm.alloc().battleId(), pm.initialSnap()));
        });

        assertEquals(ActiveBattleState.ACTIVE_ROOM, res.state());
        assertEquals(pm.alloc().battleId(), res.battleId());
        assertNotNull(res.roomSnapshot());
    }

    @Test
    void forcedInterleavingB_step1MissThenStalledAtInitReturnsRecovering() throws Exception {
        UserProfile p1 = newUser("B1");
        UserProfile p2 = newUser("B2");
        String t1 = "tk-B-" + UUID.randomUUID();
        String t2 = "tk-B2-" + UUID.randomUUID();
        PreparedMatch pm = allocateAndReadyCommit(p1, p2, t1, t2);

        ActiveBattleResponse res = activeQueryService.queryActiveState(p1.id(), t1, () -> {
            // Commits Redis + no-TTL ticket:battle:{T}, but stalls BEFORE SQL ACTIVE promotion
            var cr = matchmaking.commitMatchInRedis(pm.inc(), pm.leaseToken(), pm.alloc(), pm.p1Ticket(), pm.p2Ticket(), pm.initialSnap());
            assertTrue(cr.ok(), cr.statusOrReason());
        });

        assertEquals(ActiveBattleState.RECOVERING, res.state());
        assertEquals(pm.alloc().battleId(), res.battleId());
        assertNotNull(res.retryAfterMs());
    }

    @Test
    void forcedInterleavingC_step1MissThenSettledAndCleanedUpReturnsConfirmed() throws Exception {
        UserProfile p1 = newUser("C1");
        UserProfile p2 = newUser("C2");
        String t1 = "tk-C-" + UUID.randomUUID();
        String t2 = "tk-C2-" + UUID.randomUUID();
        PreparedMatch pm = allocateAndReadyCommit(p1, p2, t1, t2);

        ActiveBattleResponse res = activeQueryService.queryActiveState(p1.id(), t1, () -> {
            var cr = matchmaking.commitMatchInRedis(pm.inc(), pm.leaseToken(), pm.alloc(), pm.p1Ticket(), pm.p2Ticket(), pm.initialSnap());
            assertTrue(cr.ok(), cr.statusOrReason());
            assertEquals(PromoteStatus.PROMOTED, matchmaking.promoteBattleToActive(pm.alloc().battleId(), pm.inc().runtimeGeneration()));
            var sr = settlementService.settleReadyTimeout(pm.inc().runtimeGeneration(), pm.alloc().battleId());
            assertTrue(sr.settled());
            assertNotNull(sr.confirmedAtMs());
            assertNull(redis.opsForValue().get(RedisKeys.ticketBattle(pm.inc().runtimeGeneration(), t1)));
        });

        assertEquals(ActiveBattleState.CONFIRMED, res.state());
        assertNotNull(res.outcome());
        assertEquals("ABORTED", res.outcome().status());
        assertEquals("READY_TIMEOUT", res.outcome().finishReason());
        assertNotNull(res.outcome().confirmedAtMs());
    }

    @Test
    void forcedInterleavingD_extendedInitStallExceedingTenMinThenTerminalCleanupAndCommitAbortedNotFound() throws Exception {
        UserProfile p1 = newUser("D1");
        UserProfile p2 = newUser("D2");
        String t1 = "tk-D-" + UUID.randomUUID();
        String t2 = "tk-D2-" + UUID.randomUUID();
        PreparedMatch pm = allocateAndReadyCommit(p1, p2, t1, t2);

        var cr = matchmaking.commitMatchInRedis(pm.inc(), pm.leaseToken(), pm.alloc(), pm.p1Ticket(), pm.p2Ticket(), pm.initialSnap());
        assertTrue(cr.ok(), cr.statusOrReason());

        // Verify no-TTL invariant on ticket:battle:{T}
        Long ttl = redis.getExpire(RedisKeys.ticketBattle(pm.inc().runtimeGeneration(), t1));
        assertEquals(-1L, ttl, "ticket:battle marker must have NO TTL (-1)");

        // Simulate stall longer than 10 minutes while SQL remains INIT
        jdbcTemplate.update("UPDATE battle_record SET created_at = NOW() - INTERVAL 15 MINUTE WHERE id = ?",
                pm.alloc().battleId());

        ActiveBattleResponse stalled = activeQueryService.queryActiveState(p1.id(), t1);
        assertEquals(ActiveBattleState.RECOVERING, stalled.state());

        // Now admit and commit user-visible terminal outcome + cleanup
        assertEquals(PromoteStatus.PROMOTED, matchmaking.promoteBattleToActive(pm.alloc().battleId(), pm.inc().runtimeGeneration()));
        var sr = settlementService.settleReadyTimeout(pm.inc().runtimeGeneration(), pm.alloc().battleId());
        assertNotNull(sr.confirmedAtMs());
        assertNull(redis.opsForValue().get(RedisKeys.ticketBattle(pm.inc().runtimeGeneration(), t1)));

        ActiveBattleResponse afterCleanup = activeQueryService.queryActiveState(p1.id(), t1);
        assertEquals(ActiveBattleState.CONFIRMED, afterCleanup.state());
        assertEquals("READY_TIMEOUT", afterCleanup.outcome().finishReason());

        // Never-admitted INIT aborted as COMMIT_ABORTED returns NOT_FOUND after cleanup
        UserProfile p3 = newUser("D3");
        UserProfile p4 = newUser("D4");
        String t3 = "tk-D3-" + UUID.randomUUID();
        String t4 = "tk-D4-" + UUID.randomUUID();
        PreparedMatch pmNever = allocateAndReadyCommit(p3, p4, t3, t4);
        assertTrue(matchmaking.commitMatchInRedis(pmNever.inc(), pmNever.leaseToken(), pmNever.alloc(),
                pmNever.p1Ticket(), pmNever.p2Ticket(), pmNever.initialSnap()).ok());
        var silentAbort = settlementService.settleReadyTimeout(pmNever.inc().runtimeGeneration(), pmNever.alloc().battleId());
        assertNull(silentAbort.confirmedAtMs());
        assertEquals("COMMIT_ABORTED", silentAbort.finishReason());
        assertEquals(ActiveBattleState.NOT_FOUND, activeQueryService.queryActiveState(p3.id(), t3).state());
    }

    @Test
    void admissionVsReadyTimeoutSerializationAndIdempotentActiveRetry() throws Exception {
        // Race 1: READY_TIMEOUT runs while SQL row is still INIT -> wins with COMMIT_ABORTED and suppresses admission
        UserProfile p1 = newUser("R1A");
        UserProfile p2 = newUser("R1B");
        PreparedMatch pm1 = allocateAndReadyCommit(p1, p2, "tk-r1-" + UUID.randomUUID(), "tk-r2-" + UUID.randomUUID());
        assertTrue(matchmaking.commitMatchInRedis(pm1.inc(), pm1.leaseToken(), pm1.alloc(),
                pm1.p1Ticket(), pm1.p2Ticket(), pm1.initialSnap()).ok());

        var rt1 = settlementService.settleReadyTimeout(pm1.inc().runtimeGeneration(), pm1.alloc().battleId());
        assertEquals("ABORTED", rt1.status());
        assertEquals("COMMIT_ABORTED", rt1.finishReason());
        assertNull(rt1.confirmedAtMs());
        assertEquals(PromoteStatus.TERMINAL_OR_STALE,
                matchmaking.promoteBattleToActive(pm1.alloc().battleId(), pm1.inc().runtimeGeneration()));
        assertFalse(matchmaking.markRoomAdmittedAndNotify(pm1.inc(), pm1.alloc().battleId(), pm1.initialSnap()));

        // Race 2: ACTIVE wins first; idempotent same-gen retry succeeds; then READY_TIMEOUT writes visible READY_TIMEOUT
        UserProfile p3 = newUser("R2A");
        UserProfile p4 = newUser("R2B");
        PreparedMatch pm2 = allocateAndReadyCommit(p3, p4, "tk-r3-" + UUID.randomUUID(), "tk-r4-" + UUID.randomUUID());
        assertTrue(matchmaking.commitMatchInRedis(pm2.inc(), pm2.leaseToken(), pm2.alloc(),
                pm2.p1Ticket(), pm2.p2Ticket(), pm2.initialSnap()).ok());
        assertEquals(PromoteStatus.PROMOTED,
                matchmaking.promoteBattleToActive(pm2.alloc().battleId(), pm2.inc().runtimeGeneration()));
        assertEquals(PromoteStatus.IDEMPOTENT_ACTIVE,
                matchmaking.promoteBattleToActive(pm2.alloc().battleId(), pm2.inc().runtimeGeneration()));
        var rt2 = settlementService.settleReadyTimeout(pm2.inc().runtimeGeneration(), pm2.alloc().battleId());
        assertEquals("ABORTED", rt2.status());
        assertEquals("READY_TIMEOUT", rt2.finishReason());
        assertNotNull(rt2.confirmedAtMs());
    }

    @Test
    void matchCommitReceiptRetryAndReapCheckFencing() throws Exception {
        UserProfile p1 = newUser("M1");
        UserProfile p2 = newUser("M2");
        PreparedMatch pm = allocateAndReadyCommit(p1, p2, "tk-m1-" + UUID.randomUUID(), "tk-m2-" + UUID.randomUUID());

        var c1 = matchmaking.commitMatchInRedis(pm.inc(), pm.leaseToken(), pm.alloc(),
                pm.p1Ticket(), pm.p2Ticket(), pm.initialSnap());
        assertTrue(c1.ok());
        assertFalse(c1.alreadyCommitted());

        var c2 = matchmaking.commitMatchInRedis(pm.inc(), pm.leaseToken(), pm.alloc(),
                pm.p1Ticket(), pm.p2Ticket(), pm.initialSnap());
        assertTrue(c2.ok());
        assertTrue(c2.alreadyCommitted());

        // Allocate orphan INIT without Redis receipt while lease is active
        UserProfile p3 = newUser("M3");
        String orphanAttempt = UUID.randomUUID().toString();
        createdAttempts.add(orphanAttempt);
        ModeSpec mode = catalogRepo.findModeById(1).orElseThrow();
        AllocatedBattle orphan = matchmaking.allocateInitBattle(
                pm.inc().runtimeGeneration(), orphanAttempt, BattleType.BOT_PRACTICE, 1, 1, false,
                p3.id(), "tk-orp-" + UUID.randomUUID(), 0L, "",
                assembler.assemble(mode, 5, 99L, Set.of(ClientCapability.HANDWRITING_17))
        );
        createdBattles.add(orphan.battleId());
        String leaseKey = RedisKeys.matchLease(pm.inc().runtimeGeneration(), 1);

        assertEquals("LEASE_STILL_ACTIVE",
                matchmaking.reapOrphanInitBattle(pm.inc(), leaseKey, pm.leaseToken(), orphan.battleId(), orphanAttempt));
        assertEquals("INIT", battleMapper.selectById(orphan.battleId()).getStatus());

        var wrongInc = new RuntimeMetaPort.RuntimeIncarnation(
                pm.inc().runtimeGeneration(), "wrong_run_id", pm.inc().redisReplId(),
                pm.inc().recoveryEpoch(), pm.inc().recoveryState()
        );
        assertEquals("INCARNATION_MISMATCH",
                matchmaking.reapOrphanInitBattle(wrongInc, leaseKey, pm.leaseToken(), orphan.battleId(), orphanAttempt));
        assertEquals("INIT", battleMapper.selectById(orphan.battleId()).getStatus());

        redis.delete(leaseKey);
        assertEquals("PROVABLY_UNCOMMITTED",
                matchmaking.reapOrphanInitBattle(pm.inc(), leaseKey, pm.leaseToken(), orphan.battleId(), orphanAttempt));
        BattleRecordEntity reaped = battleMapper.selectById(orphan.battleId());
        assertEquals("ABORTED", reaped.getStatus());
        assertEquals("COMMIT_ABORTED", reaped.getFinishReason());
        assertNull(reaped.getConfirmedAtMs());
    }

    @Test
    void sessionCapabilityHeartbeatPresenceAndNoTicketAdmittedZeroFencing() throws Exception {
        var inc = runtimeMeta.current();
        long gen = inc.runtimeGeneration();

        // 1. Stale sessionGen rejected by matchJoin
        UserProfile p1 = newUser("F1");
        var b1 = sessionRegistry.bindSession(inc, p1.id(), "n1", "c1", Set.of(ClientCapability.HANDWRITING_17));
        var b2 = sessionRegistry.bindSession(inc, p1.id(), "n1", "c2", Set.of(ClientCapability.HANDWRITING_17));
        assertThrows(DomainException.class,
                () -> matchmaking.joinQueue(p1.id(), 1, "tk-stale-" + UUID.randomUUID(), b1.sessionGen()));

        // 2. Modified capabilities on reconnect without refreshing queued ticket rejected by match_commit
        String tCap = "tk-cap-" + UUID.randomUUID();
        createdTickets.add(tCap);
        MatchTicket oldTicket = objectMapper.readValue(
                matchmaking.joinQueue(p1.id(), 1, tCap, b2.sessionGen()), MatchTicket.class);
        var bChangedCap = sessionRegistry.bindSession(inc, p1.id(), "n1", "c3",
                Set.of(ClientCapability.HANDWRITING_17, ClientCapability.DECIMAL_KEYPAD));
        assertNotEquals(b2.capabilityRev(), bChangedCap.capabilityRev());

        String leaseTok = coordLeaseToken;
        String leaseKey = RedisKeys.matchLease(gen, 1);
        extraRedisKeys.add(leaseKey);
        assertTrue(matchmaking.renewOrAcquireLease(inc, 1, leaseTok));
        ModeSpec mode = catalogRepo.findModeById(1).orElseThrow();
        String capAtt = UUID.randomUUID().toString();
        createdAttempts.add(capAtt);
        AllocatedBattle capAlloc = matchmaking.allocateInitBattle(
                gen, capAtt, BattleType.BOT_PRACTICE, 1, 1, false,
                p1.id(), tCap, 0L, "",
                assembler.assemble(mode, 5, 11L, Set.of(ClientCapability.HANDWRITING_17))
        );
        createdBattles.add(capAlloc.battleId());
        RoomSnapshot capSnap = matchmaking.buildInitialRoomSnapshot(gen, capAlloc, oldTicket, null, 1L);
        var capCommit = matchmaking.commitMatchInRedis(inc, leaseTok, capAlloc, oldTicket, null, capSnap);
        assertFalse(capCommit.ok());
        assertTrue(capCommit.statusOrReason().contains("CAPABILITY_CHANGED")
                || capCommit.statusOrReason().contains("SESSION_CHANGED"), capCommit.statusOrReason());

        // Clear stale queue entry before next scenario
        redis.delete(RedisKeys.matchTicket(gen, p1.id()));
        redis.opsForZSet().remove(RedisKeys.matchQueue(gen, 1), String.valueOf(p1.id()));

        // 3. No-ticket queryActiveState promotes admitted=0 ACTIVE room, plus heartbeat & presence expiry fencing
        UserProfile pA = newUser("FA");
        UserProfile pB = newUser("FB");
        String tkA = "tk-fa-" + UUID.randomUUID();
        String tkB = "tk-fb-" + UUID.randomUUID();
        PreparedMatch pm = allocateAndReadyCommit(pA, pB, tkA, tkB);
        assertTrue(matchmaking.commitMatchInRedis(pm.inc(), pm.leaseToken(), pm.alloc(),
                pm.p1Ticket(), pm.p2Ticket(), pm.initialSnap()).ok());
        assertEquals(PromoteStatus.PROMOTED, matchmaking.promoteBattleToActive(pm.alloc().battleId(), gen));

        // Note: admitted is still 0 in Redis, no-ticket query MUST return new ACTIVE_ROOM and mark admitted=1
        ActiveBattleResponse noTicketRes = activeQueryService.queryActiveState(pA.id(), null);
        assertEquals(ActiveBattleState.ACTIVE_ROOM, noTicketRes.state());
        assertEquals(pm.alloc().battleId(), noTicketRes.battleId());
        assertTrue(roomAdapter.loadRoom(gen, pm.alloc().battleId()).orElseThrow().admitted());

        // Advance room to PLAYING cleanly
        assertTrue(commandService.processMarkReady(pA.id(), pm.p1Ticket().sessionGen(), pm.alloc().battleId()));
        assertTrue(commandService.processMarkReady(pB.id(), pm.p2Ticket().sessionGen(), pm.alloc().battleId()));
        long countdownEnd = roomAdapter.loadRoom(gen, pm.alloc().battleId()).orElseThrow().snapshot().countdownEndMs();
        while (roomAdapter.readRedisTimeMs() < countdownEnd) {
            Thread.sleep(100);
        }
        String cdMember = roomAdapter.loadRoom(gen, pm.alloc().battleId()).orElseThrow()
                .snapshot().activeTimerMembers().get(TimerType.COUNTDOWN_END.name());
        assertTrue(commandService.processTimerMember(cdMember));
        var playingLoaded = roomAdapter.loadRoom(gen, pm.alloc().battleId()).orElseThrow();
        assertEquals(RoomPhase.PLAYING, playingLoaded.snapshot().phase());

        long oldExp = playingLoaded.p1PresenceExpMs();
        String oldPresMember = playingLoaded.p1PresenceTimerMember();

        // Active heartbeat renews lease; stale PRESENCE_EXPIRE timer member is rejected
        var hb = commandService.processHeartbeat(pA.id(), pm.p1Ticket().sessionGen(), pm.alloc().battleId());
        assertTrue(hb.ok(), hb.reason());
        assertTrue(hb.newExpiryMs() >= oldExp);
        assertFalse(commandService.processTimerMember(oldPresMember));

        // Simulate expired presence lease in Redis Hash: late heartbeat MUST fail with LEASE_EXPIRED
        long expiredTs = roomAdapter.readRedisTimeMs() - 500L;
        redis.opsForHash().put(RedisKeys.roomHash(gen, pm.alloc().battleId()),
                "p1_presence_expiry_ms", String.valueOf(expiredTs));
        var lateHb = commandService.processHeartbeat(pA.id(), pm.p1Ticket().sessionGen(), pm.alloc().battleId());
        assertFalse(lateHb.ok());
        assertEquals("LEASE_EXPIRED", lateHb.reason());

        // Firing current PRESENCE_EXPIRE anchors disconnectDeadline to expiredTs + 15_000
        String curPresMember = roomAdapter.loadRoom(gen, pm.alloc().battleId()).orElseThrow().p1PresenceTimerMember();
        assertTrue(commandService.processTimerMember(curPresMember));
        var afterExpire = roomAdapter.loadRoom(gen, pm.alloc().battleId()).orElseThrow().snapshot();
        assertFalse(afterExpire.p1().connected());
        assertEquals(expiredTs + BattleRoomFsm.DISCONNECT_GRACE_MS, afterExpire.p1().disconnectDeadlineMs());
    }
}
