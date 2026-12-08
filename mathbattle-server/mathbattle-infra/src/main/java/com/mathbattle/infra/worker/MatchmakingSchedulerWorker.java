package com.mathbattle.infra.worker;

import com.mathbattle.domain.port.CatalogRepositoryPort;
import com.mathbattle.domain.question.PlaylistSpec;
import com.mathbattle.infra.battle.MatchmakingCoordinatorService;
import com.mathbattle.infra.config.MathBattleProperties;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Component
@ConditionalOnProperty(name = "mathbattle.workers.enabled", havingValue = "true", matchIfMissing = true)
public class MatchmakingSchedulerWorker {
    private static final Logger log = LoggerFactory.getLogger(MatchmakingSchedulerWorker.class);

    private final CatalogRepositoryPort catalogRepo;
    private final MatchmakingCoordinatorService matchmaking;
    private final String instanceToken;
    private final ExecutorService virtualExecutor = Executors.newVirtualThreadPerTaskExecutor();

    public MatchmakingSchedulerWorker(
            CatalogRepositoryPort catalogRepo,
            MatchmakingCoordinatorService matchmaking,
            MathBattleProperties props
    ) {
        this.catalogRepo = catalogRepo;
        this.matchmaking = matchmaking;
        this.instanceToken = (props.nodeId() != null ? props.nodeId() : "node") + ":" + UUID.randomUUID();
    }

    @PreDestroy
    public void shutdown() {
        virtualExecutor.shutdown();
    }

    @Scheduled(fixedDelay = 500L)
    public void pollAllPlaylists() {
        List<PlaylistSpec> playlists = catalogRepo.getPlaylists();
        List<CompletableFuture<Void>> futures = new ArrayList<>(playlists.size());
        for (PlaylistSpec pl : playlists) {
            if (!pl.enabled()) {
                continue;
            }
            futures.add(CompletableFuture.runAsync(() -> {
                try {
                    matchmaking.pollAndMatchPlaylist(pl.playlistId(), instanceToken + ":pl" + pl.playlistId());
                } catch (Exception e) {
                    log.warn("Matchmaking poll error on playlist={}", pl.playlistId(), e);
                }
            }, virtualExecutor));
        }
        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
    }
}
