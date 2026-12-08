package com.mathbattle.infra.worker;

import com.mathbattle.domain.port.RuntimeMetaPort;
import com.mathbattle.infra.battle.BattleRoomCommandService;
import com.mathbattle.infra.battle.RedisBattleRoomAdapter;
import com.mathbattle.infra.metrics.BattleMetrics;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Component
@ConditionalOnProperty(name = "mathbattle.workers.enabled", havingValue = "true", matchIfMissing = true)
public class BattleTimerWorker {
    private static final Logger log = LoggerFactory.getLogger(BattleTimerWorker.class);

    private final RuntimeMetaPort runtimeMeta;
    private final RedisBattleRoomAdapter roomAdapter;
    private final BattleRoomCommandService commandService;
    private final BattleMetrics metrics;
    private final ExecutorService virtualExecutor = Executors.newVirtualThreadPerTaskExecutor();

    public BattleTimerWorker(
            RuntimeMetaPort runtimeMeta,
            RedisBattleRoomAdapter roomAdapter,
            BattleRoomCommandService commandService,
            BattleMetrics metrics
    ) {
        this.runtimeMeta = runtimeMeta;
        this.roomAdapter = roomAdapter;
        this.commandService = commandService;
        this.metrics = metrics;
    }

    @PreDestroy
    public void shutdown() {
        virtualExecutor.shutdown();
    }

    @Scheduled(fixedDelay = 200L)
    public void processDueTimers() {
        var inc = runtimeMeta.current();
        if (inc.recoveryState() != RuntimeMetaPort.RecoveryState.OPEN) {
            return;
        }
        long gen = inc.runtimeGeneration();
        long nowMs = roomAdapter.readRedisTimeMs();
        List<RedisBattleRoomAdapter.DueTimer> timers = roomAdapter.listDueTimersWithScores(gen, nowMs, 100);
        if (timers.isEmpty()) {
            return;
        }

        // Group by battleId so timers on the same room remain serial while distinct rooms execute concurrently
        Map<String, List<RedisBattleRoomAdapter.DueTimer>> byBattle = new LinkedHashMap<>();
        for (RedisBattleRoomAdapter.DueTimer due : timers) {
            String member = due.member();
            int sep = member.indexOf(':');
            String battleKey = sep > 0 ? member.substring(0, sep) : member;
            byBattle.computeIfAbsent(battleKey, k -> new ArrayList<>()).add(due);
        }

        List<CompletableFuture<Void>> futures = new ArrayList<>(byBattle.size());
        for (List<RedisBattleRoomAdapter.DueTimer> group : byBattle.values()) {
            futures.add(CompletableFuture.runAsync(() -> {
                for (RedisBattleRoomAdapter.DueTimer due : group) {
                    metrics.recordTimerLagMs(Math.max(0L, nowMs - due.dueAtMs()));
                    try {
                        commandService.processTimerMember(due.member());
                    } catch (Exception e) {
                        log.warn("Timer processing failed for member={}, backing off 2s to avoid head-of-line blocking",
                                due.member(), e);
                        roomAdapter.deferTimer(gen, due.member(), nowMs + 2_000L);
                    }
                }
            }, virtualExecutor));
        }
        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
    }
}
