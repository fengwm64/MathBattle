package com.mathbattle.infra.runtime;

import com.mathbattle.domain.port.RuntimeMetaPort;
import com.mathbattle.infra.persistence.entity.SysRuntimeMetaEntity;
import com.mathbattle.infra.persistence.mapper.BattleRecordMapper;
import com.mathbattle.infra.persistence.mapper.SysRuntimeMetaMapper;
import com.mathbattle.infra.redis.RedisLeaderboardAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Properties;

/**
 * Coordinates generation-namespaced non-destructive recovery and incarnation fencing
 * across MySQL sys_runtime_meta and Redis INFO server/replication + mb:runtime:meta.
 */
@Component
@Order(2)
public class RuntimeIncarnationManager implements RuntimeMetaPort, ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(RuntimeIncarnationManager.class);
    public static final String RUNTIME_META_KEY = "mb:runtime:meta";

    private final SysRuntimeMetaMapper runtimeMetaMapper;
    private final BattleRecordMapper battleRecordMapper;
    private final StringRedisTemplate redis;
    @SuppressWarnings("rawtypes")
    private final DefaultRedisScript<List> advanceScript;
    private final RedisLeaderboardAdapter leaderboardAdapter;
    private final TransactionTemplate txTemplate;

    private volatile RuntimeIncarnation cached;

    public RuntimeIncarnationManager(
            SysRuntimeMetaMapper runtimeMetaMapper,
            BattleRecordMapper battleRecordMapper,
            StringRedisTemplate redis,
            @SuppressWarnings("rawtypes") DefaultRedisScript<List> runtimeMetaAdvanceScript,
            RedisLeaderboardAdapter leaderboardAdapter,
            TransactionTemplate txTemplate
    ) {
        this.runtimeMetaMapper = runtimeMetaMapper;
        this.battleRecordMapper = battleRecordMapper;
        this.redis = redis;
        this.advanceScript = runtimeMetaAdvanceScript;
        this.leaderboardAdapter = leaderboardAdapter;
        this.txTemplate = txTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        ensureSynchronized();
    }

    @Override
    public RuntimeIncarnation current() {
        RuntimeIncarnation c = cached;
        if (c == null) {
            return ensureSynchronized();
        }
        return c;
    }

    @Override
    public RuntimeIncarnation resync() {
        return ensureSynchronized();
    }

    public synchronized RuntimeIncarnation ensureSynchronized() {
        LiveRedisIdentity live = fetchLiveRedisIdentity();
        if (!"master".equals(live.role())) {
            throw new IllegalStateException("Configured Redis endpoint is not primary master, role=" + live.role());
        }

        String redisMarker = redis.opsForValue().get(RUNTIME_META_KEY);
        SysRuntimeMetaEntity currentDb = runtimeMetaMapper.selectById(1);
        if (currentDb != null
                && "OPEN".equals(currentDb.getRecoveryState())
                && live.runId().equals(currentDb.getRedisRunId())
                && live.replId().equals(currentDb.getRedisReplId())) {
            String expectedMarker = currentDb.getRuntimeGeneration() + ":" + live.runId() + ":" + live.replId();
            if (expectedMarker.equals(redisMarker)) {
                leaderboardAdapter.rebuildFromMySql();
                cached = toRecord(currentDb);
                log.info("Attached to existing OPEN Redis incarnation: gen={}, runId={}, replId={}",
                        cached.runtimeGeneration(), cached.redisRunId(), cached.redisReplId());
                return cached;
            }
        }

        // Coordinated generation rollover (non-destructive, zero FLUSHDB)
        Step1Result step1 = txTemplate.execute(status -> {
            SysRuntimeMetaEntity locked = runtimeMetaMapper.selectForUpdate();
            if (locked == null) {
                throw new IllegalStateException("sys_runtime_meta row id=1 missing");
            }
            LiveRedisIdentity rechecked = fetchLiveRedisIdentity();
            String latestMarker = redis.opsForValue().get(RUNTIME_META_KEY);
            if ("OPEN".equals(locked.getRecoveryState())
                    && rechecked.runId().equals(locked.getRedisRunId())
                    && rechecked.replId().equals(locked.getRedisReplId())) {
                String expected = locked.getRuntimeGeneration() + ":" + rechecked.runId() + ":" + rechecked.replId();
                if (expected.equals(latestMarker)) {
                    return new Step1Result(true, locked.getRuntimeGeneration(), locked.getRecoveryEpoch(), rechecked);
                }
            }

            long newGen = locked.getRuntimeGeneration() + 1;
            long newEpoch = locked.getRecoveryEpoch() + 1;
            int updated = runtimeMetaMapper.advanceToRecovering(
                    newGen, rechecked.runId(), rechecked.replId(), newEpoch, locked.getRecoveryEpoch());
            if (updated != 1) {
                throw new IllegalStateException("Failed to advance sys_runtime_meta recovery epoch");
            }
            int abortedInit = battleRecordMapper.closeOldInitAsCommitAborted(newGen);
            int closedActive = battleRecordMapper.closeOldActiveAsNoContest(newGen);
            log.info("Generation rollover G={} (epoch={}) closed old INIT={}, old ACTIVE={}",
                    newGen, newEpoch, abortedInit, closedActive);
            return new Step1Result(false, newGen, newEpoch, rechecked);
        });

        if (step1 == null) {
            throw new IllegalStateException("Rollover transaction returned null");
        }

        if (step1.alreadyOpen()) {
            leaderboardAdapter.rebuildFromMySql();
            SysRuntimeMetaEntity fresh = runtimeMetaMapper.selectById(1);
            cached = toRecord(fresh);
            return cached;
        }

        // Advance Redis marker monotonically via Lua, with lost-reply verification
        String expectedMarker = step1.newGen() + ":" + step1.identity().runId() + ":" + step1.identity().replId();
        @SuppressWarnings("unchecked")
        List<Object> luaRes = advanceScript != null ? redis.execute(
                advanceScript,
                List.of(RUNTIME_META_KEY),
                String.valueOf(step1.newGen()),
                step1.identity().runId(),
                step1.identity().replId()
        ) : null;

        if (luaRes == null || luaRes.isEmpty() || !"OK".equals(String.valueOf(luaRes.get(0)))) {
            // Lost-reply / ambiguity verification: inspect BOTH Redis live marker and MySQL epoch
            LiveRedisIdentity verifyRedis = fetchLiveRedisIdentity();
            String verifyMarker = redis.opsForValue().get(RUNTIME_META_KEY);
            SysRuntimeMetaEntity verifyDb = runtimeMetaMapper.selectById(1);
            boolean matchesBoth = "master".equals(verifyRedis.role())
                    && verifyMarker != null && verifyMarker.equals(expectedMarker)
                    && verifyDb != null
                    && verifyDb.getRuntimeGeneration().equals(step1.newGen())
                    && verifyDb.getRecoveryEpoch().equals(step1.newEpoch())
                    && "RECOVERING".equals(verifyDb.getRecoveryState());
            if (!matchesBoth) {
                throw new IllegalStateException("Redis runtime_meta_advance failed or superseded: " + luaRes);
            }
        }

        leaderboardAdapter.rebuildFromMySql();

        // CAS reopen in MySQL
        Integer reopened = txTemplate.execute(status ->
                runtimeMetaMapper.reopenOpen(step1.newGen(), step1.newEpoch()));
        if (reopened == null || reopened != 1) {
            throw new IllegalStateException("Coordinator superseded before CAS reopen for gen=" + step1.newGen());
        }

        SysRuntimeMetaEntity opened = runtimeMetaMapper.selectById(1);
        cached = toRecord(opened);
        log.info("Runtime incarnation OPEN: gen={}, epoch={}, runId={}, replId={}",
                cached.runtimeGeneration(), cached.recoveryEpoch(), cached.redisRunId(), cached.redisReplId());
        return cached;
    }

    private LiveRedisIdentity fetchLiveRedisIdentity() {
        Properties server = redis.execute((RedisCallback<Properties>) conn -> conn.serverCommands().info("server"));
        Properties repl = redis.execute((RedisCallback<Properties>) conn -> conn.serverCommands().info("replication"));
        if (server == null || repl == null) {
            throw new IllegalStateException("Failed to fetch Redis INFO server/replication");
        }
        String runId = server.getProperty("run_id", "");
        String role = repl.getProperty("role", "");
        String replId = repl.getProperty("master_replid", "");
        return new LiveRedisIdentity(role, runId, replId);
    }

    private static RuntimeIncarnation toRecord(SysRuntimeMetaEntity e) {
        return new RuntimeIncarnation(
                e.getRuntimeGeneration(),
                e.getRedisRunId(),
                e.getRedisReplId(),
                e.getRecoveryEpoch(),
                RecoveryState.valueOf(e.getRecoveryState())
        );
    }

    private record LiveRedisIdentity(String role, String runId, String replId) {
    }

    private record Step1Result(boolean alreadyOpen, long newGen, long newEpoch, LiveRedisIdentity identity) {
    }
}
