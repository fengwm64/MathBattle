package com.mathbattle.infra.worker;

import com.mathbattle.domain.port.RuntimeMetaPort;
import com.mathbattle.infra.battle.BattleSettlementService;
import com.mathbattle.infra.battle.RedisBattleRoomAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@ConditionalOnProperty(name = "mathbattle.workers.enabled", havingValue = "true", matchIfMissing = true)
public class BattleSettlementWorker {
    private static final Logger log = LoggerFactory.getLogger(BattleSettlementWorker.class);

    private final RuntimeMetaPort runtimeMeta;
    private final RedisBattleRoomAdapter roomAdapter;
    private final BattleSettlementService settlementService;

    public BattleSettlementWorker(
            RuntimeMetaPort runtimeMeta,
            RedisBattleRoomAdapter roomAdapter,
            BattleSettlementService settlementService
    ) {
        this.runtimeMeta = runtimeMeta;
        this.roomAdapter = roomAdapter;
        this.settlementService = settlementService;
    }

    @Scheduled(fixedDelay = 500L)
    public void sweepPendingSettlements() {
        var inc = runtimeMeta.current();
        if (inc.recoveryState() != RuntimeMetaPort.RecoveryState.OPEN) {
            return;
        }
        long gen = inc.runtimeGeneration();
        long nowMs = roomAdapter.readRedisTimeMs();
        List<Long> battleIds = roomAdapter.listPendingSettlements(gen, nowMs, 50);
        for (Long battleId : battleIds) {
            try {
                settlementService.settleBattle(gen, battleId);
            } catch (Exception e) {
                log.warn("Settlement sweep failed for battleId={}, backing off 2s to avoid head-of-line blocking", battleId, e);
                roomAdapter.deferSettlement(gen, battleId, nowMs + 2_000L);
            }
        }
    }
}
