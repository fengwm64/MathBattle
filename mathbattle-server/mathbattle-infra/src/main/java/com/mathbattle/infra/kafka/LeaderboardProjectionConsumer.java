package com.mathbattle.infra.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mathbattle.infra.battle.RedisBattleRoomAdapter;
import com.mathbattle.infra.metrics.BattleMetrics;
import com.mathbattle.infra.redis.RedisLeaderboardAdapter;
import com.mathbattle.protocol.event.BattleConfirmedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Component
public class LeaderboardProjectionConsumer {
    private static final Logger log = LoggerFactory.getLogger(LeaderboardProjectionConsumer.class);

    private final ObjectMapper objectMapper;
    private final RedisLeaderboardAdapter leaderboardAdapter;
    private final RedisBattleRoomAdapter roomAdapter;
    private final BattleMetrics metrics;

    public LeaderboardProjectionConsumer(
            ObjectMapper objectMapper,
            RedisLeaderboardAdapter leaderboardAdapter,
            RedisBattleRoomAdapter roomAdapter,
            BattleMetrics metrics
    ) {
        this.objectMapper = objectMapper;
        this.leaderboardAdapter = leaderboardAdapter;
        this.roomAdapter = roomAdapter;
        this.metrics = metrics;
    }

    @KafkaListener(
            id = "lb-projection-listener",
            topics = "${mathbattle.kafka.battle-confirmed-topic:mathbattle.battle.confirmed}",
            groupId = "cg-leaderboard-projection"
    )
    public void onMessage(String payloadJson, Acknowledgment ack) throws Exception {
        BattleConfirmedEvent ev = objectMapper.readValue(payloadJson, BattleConfirmedEvent.class);
        if (ev.rated()) {
            Instant ts = Instant.ofEpochMilli(ev.confirmedAtMs());
            if (ev.p1UserId() != null && ev.p1UserId() > 0L) {
                leaderboardAdapter.upsertIfNewer(
                        ev.p1UserId(),
                        ev.p1Rating(),
                        Long.parseUnsignedLong(ev.p1RatingRevision()),
                        ts
                );
            }
            if (ev.p2UserId() != null && ev.p2UserId() > 0L) {
                leaderboardAdapter.upsertIfNewer(
                        ev.p2UserId(),
                        ev.p2Rating(),
                        Long.parseUnsignedLong(ev.p2RatingRevision()),
                        ts
                );
            }
        }
        ack.acknowledge();
        long localNowMs = System.currentTimeMillis();
        long lagMs = Math.abs(localNowMs - ev.confirmedAtMs()) <= 60_000L
                ? Math.max(0L, localNowMs - ev.confirmedAtMs())
                : Math.max(0L, roomAdapter.readRedisTimeMs() - ev.confirmedAtMs());
        metrics.recordProjectionLagMs(lagMs);
        log.debug("Leaderboard projection processed battleId={} rated={} lagMs={}", ev.battleId(), ev.rated(), lagMs);
    }
}
