package com.mathbattle.app;

import com.mathbattle.domain.errorbook.ErrorbookItem;
import com.mathbattle.domain.port.CatalogRepositoryPort;
import com.mathbattle.domain.port.ErrorbookRepositoryPort;
import com.mathbattle.domain.port.RuntimeMetaPort;
import com.mathbattle.domain.question.ModeSpec;
import com.mathbattle.domain.question.RankTierSpec;
import com.mathbattle.infra.redis.RedisLeaderboardAdapter;
import com.mathbattle.infra.runtime.RuntimeIncarnationManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"mathbattle.workers.enabled=false", "mathbattle.ws.enabled=false"}
)
@EnabledIfEnvironmentVariable(named = "RUN_LIVE_TESTS", matches = "true")
class LiveInfraIntegrationTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private CatalogRepositoryPort catalogRepository;

    @Autowired
    private RuntimeIncarnationManager runtimeIncarnationManager;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    @Qualifier("runtimeMetaAdvanceScript")
    @SuppressWarnings("rawtypes")
    private DefaultRedisScript<List> runtimeMetaAdvanceScript;

    @Autowired
    @Qualifier("lbUpsertIfNewerScript")
    private DefaultRedisScript<Long> lbUpsertIfNewerScript;

    @Autowired
    private ErrorbookRepositoryPort errorbookRepository;

    @Test
    void flywaySchemaCatalogAndUtcSessionAreValid() {
        String sessionTz = jdbcTemplate.queryForObject("SELECT @@session.time_zone", String.class);
        assertTrue("+00:00".equals(sessionTz) || "UTC".equalsIgnoreCase(sessionTz),
                "Expected UTC session time_zone, got " + sessionTz);

        Integer tableCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables " +
                        "WHERE table_schema = DATABASE() AND table_name <> 'flyway_schema_history'",
                Integer.class);
        assertEquals(12, tableCount);

        List<RankTierSpec> tiers = catalogRepository.getTiersWithModes();
        assertEquals(8, tiers.size());
        assertEquals(33, catalogRepository.getAllModes().size());
        assertEquals(5, catalogRepository.getPlaylists().size());

        Set<Integer> mappedModes = tiers.stream()
                .flatMap(t -> t.modes().stream())
                .map(ModeSpec::modeId)
                .collect(Collectors.toSet());
        for (int id = 1; id <= 33; id++) {
            assertTrue(mappedModes.contains(id), "Mode " + id + " must be mapped to at least one rank tier");
        }
        assertTrue(mappedModes.containsAll(Set.of(26, 28, 29, 33)));
    }

    @Test
    @SuppressWarnings("unchecked")
    void runtimeIncarnationAndLuaGenerationFenceAreMonotonic() {
        RuntimeMetaPort.RuntimeIncarnation current = runtimeIncarnationManager.current();
        assertEquals(RuntimeMetaPort.RecoveryState.OPEN, current.recoveryState());
        assertTrue(current.runtimeGeneration() >= 1L);
        assertFalse(current.redisRunId().isBlank());
        assertFalse(current.redisReplId().isBlank());

        String expectedMarker = current.runtimeGeneration() + ":" + current.redisRunId() + ":" + current.redisReplId();
        String liveMarkerBefore = redis.opsForValue().get(RuntimeIncarnationManager.RUNTIME_META_KEY);
        assertEquals(expectedMarker, liveMarkerBefore);

        List<Object> sameGenResult = redis.execute(
                runtimeMetaAdvanceScript,
                List.of(RuntimeIncarnationManager.RUNTIME_META_KEY),
                Long.toUnsignedString(current.runtimeGeneration()),
                current.redisRunId(),
                current.redisReplId()
        );
        assertNotNull(sameGenResult);
        assertEquals("ERR", String.valueOf(sameGenResult.get(0)));
        assertEquals("STALE_GENERATION", String.valueOf(sameGenResult.get(1)));

        if (current.runtimeGeneration() > 1L) {
            List<Object> olderGenResult = redis.execute(
                    runtimeMetaAdvanceScript,
                    List.of(RuntimeIncarnationManager.RUNTIME_META_KEY),
                    Long.toUnsignedString(current.runtimeGeneration() - 1L),
                    current.redisRunId(),
                    current.redisReplId()
            );
            assertNotNull(olderGenResult);
            assertEquals("ERR", String.valueOf(olderGenResult.get(0)));
            assertEquals("STALE_GENERATION", String.valueOf(olderGenResult.get(1)));
        }

        assertEquals(expectedMarker, redis.opsForValue().get(RuntimeIncarnationManager.RUNTIME_META_KEY));

        String tempKey = "mb:test:runtime:meta:" + UUID.randomUUID();
        try {
            List<Object> r1 = redis.execute(runtimeMetaAdvanceScript, List.of(tempKey),
                    "1", current.redisRunId(), current.redisReplId());
            assertNotNull(r1);
            assertEquals("OK", String.valueOf(r1.get(0)));

            List<Object> r1Dup = redis.execute(runtimeMetaAdvanceScript, List.of(tempKey),
                    "1", current.redisRunId(), current.redisReplId());
            assertNotNull(r1Dup);
            assertEquals("ERR", String.valueOf(r1Dup.get(0)));
            assertEquals("STALE_GENERATION", String.valueOf(r1Dup.get(1)));

            List<Object> r2 = redis.execute(runtimeMetaAdvanceScript, List.of(tempKey),
                    "2", current.redisRunId(), current.redisReplId());
            assertNotNull(r2);
            assertEquals("OK", String.valueOf(r2.get(0)));

            List<Object> rHigh = redis.execute(runtimeMetaAdvanceScript, List.of(tempKey),
                    "9007199254740993", current.redisRunId(), current.redisReplId());
            assertNotNull(rHigh);
            assertEquals("OK", String.valueOf(rHigh.get(0)));

            List<Object> rLower64 = redis.execute(runtimeMetaAdvanceScript, List.of(tempKey),
                    "9007199254740992", current.redisRunId(), current.redisReplId());
            assertNotNull(rLower64);
            assertEquals("ERR", String.valueOf(rLower64.get(0)));
            assertEquals("STALE_GENERATION", String.valueOf(rLower64.get(1)));
        } finally {
            redis.delete(tempKey);
        }
    }

    @Test
    void leaderboardLuaHandlesLossless64BitRevisionsBeyondDoublePrecision() {
        String suffix = UUID.randomUUID().toString();
        String zsetKey = "mb:test:lb:z:" + suffix;
        String revKey = "mb:test:lb:rev:" + suffix;
        String userId = "999999001";

        try {
            Instant t0 = Instant.ofEpochSecond(1_750_000_000L);
            String score1 = String.valueOf(RedisLeaderboardAdapter.encodeCompositeScore(1600.0, t0));
            String score2 = String.valueOf(RedisLeaderboardAdapter.encodeCompositeScore(1650.0, t0.plusSeconds(10)));

            Long inserted = redis.execute(lbUpsertIfNewerScript, List.of(zsetKey, revKey),
                    userId, score1, "9007199254740992");
            assertEquals(1L, inserted);

            Long equalSkipped = redis.execute(lbUpsertIfNewerScript, List.of(zsetKey, revKey),
                    userId, score2, "9007199254740992");
            assertEquals(0L, equalSkipped);

            Long newerAccepted = redis.execute(lbUpsertIfNewerScript, List.of(zsetKey, revKey),
                    userId, score2, "9007199254740993");
            assertEquals(1L, newerAccepted);
            assertEquals("9007199254740993", redis.opsForHash().get(revKey, userId));
            assertEquals(Double.parseDouble(score2), redis.opsForZSet().score(zsetKey, userId));

            Long staleSkipped = redis.execute(lbUpsertIfNewerScript, List.of(zsetKey, revKey),
                    userId, score1, "9007199254740992");
            assertEquals(0L, staleSkipped);
            assertEquals("9007199254740993", redis.opsForHash().get(revKey, userId));
            assertEquals(Double.parseDouble(score2), redis.opsForZSet().score(zsetKey, userId));
        } finally {
            redis.delete(List.of(zsetKey, revKey));
        }
    }

    @Test
    void errorbookRequiresThreeConsecutiveCorrectReviewsForMastery() {
        long testUserId = 999999001L;
        String fp = "test-fp-" + UUID.randomUUID();
        Instant now = Instant.now();

        try {
            errorbookRepository.upsertWrongAttempt(testUserId, 32, fp, "50% of 20", "10", "9", now);

            errorbookRepository.recordReviewOutcome(testUserId, fp, true, "10",
                    now.plusSeconds(10), now.plusSeconds(86400));
            ErrorbookItem after1 = findByFingerprint(testUserId, fp);
            assertEquals(1, after1.masteryLevel());
            assertFalse(after1.mastered());

            errorbookRepository.recordReviewOutcome(testUserId, fp, true, "10",
                    now.plusSeconds(20), now.plusSeconds(259200));
            ErrorbookItem after2 = findByFingerprint(testUserId, fp);
            assertEquals(2, after2.masteryLevel());
            assertFalse(after2.mastered());

            errorbookRepository.recordReviewOutcome(testUserId, fp, true, "10",
                    now.plusSeconds(30), now.plusSeconds(604800));
            ErrorbookItem after3 = findByFingerprint(testUserId, fp);
            assertEquals(3, after3.masteryLevel());
            assertTrue(after3.mastered());
        } finally {
            jdbcTemplate.update("DELETE FROM user_errorbook WHERE user_id = ? AND pedagogical_fingerprint = ?",
                    testUserId, fp);
        }
    }

    private ErrorbookItem findByFingerprint(long userId, String fp) {
        return errorbookRepository.listPage(userId, null, 1, 20).items().stream()
                .filter(i -> fp.equals(i.pedagogicalFingerprint()))
                .findFirst()
                .orElseThrow();
    }
}
