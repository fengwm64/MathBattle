package com.mathbattle.infra.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mathbattle.infra.persistence.mapper.AntiCheatLogMapper;
import com.mathbattle.protocol.event.BattleConfirmedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Observe-mode anti-cheat telemetry consumer. Logs anomalous speed/variance into anti_cheat_log
 * for baseline calibration without automatic user bans.
 */
@Component
public class AntiCheatTelemetryConsumer {
    private static final Logger log = LoggerFactory.getLogger(AntiCheatTelemetryConsumer.class);

    private final ObjectMapper objectMapper;
    private final AntiCheatLogMapper antiCheatMapper;

    public AntiCheatTelemetryConsumer(ObjectMapper objectMapper, AntiCheatLogMapper antiCheatMapper) {
        this.objectMapper = objectMapper;
        this.antiCheatMapper = antiCheatMapper;
    }

    @KafkaListener(
            id = "anticheat-telemetry-listener",
            topics = "${mathbattle.kafka.battle-confirmed-topic:mathbattle.battle.confirmed}",
            groupId = "cg-anticheat-telemetry"
    )
    public void onMessage(String payloadJson, Acknowledgment ack) throws Exception {
        BattleConfirmedEvent ev = objectMapper.readValue(payloadJson, BattleConfirmedEvent.class);
        if (ev.telemetry() != null && ev.battleId() != null) {
            for (BattleConfirmedEvent.PlayerTelemetry pt : ev.telemetry()) {
                if (pt.userId() == null || pt.userId() <= 0L) {
                    continue;
                }
                List<Integer> times = pt.solvedResponseTimesMs();
                if (times == null || times.isEmpty()) {
                    continue;
                }

                int minObserved = Integer.MAX_VALUE;
                for (int rt : times) {
                    minObserved = Math.min(minObserved, rt);
                }
                if (minObserved < pt.minHumanMs()) {
                    String evidence = objectMapper.writeValueAsString(Map.of(
                            "minHumanMs", pt.minHumanMs(),
                            "fastestMs", minObserved,
                            "samples", times
                    ));
                    antiCheatMapper.insertIgnore(ev.battleId(), pt.userId(), "SUPERHUMAN_SPEED", "WARN", evidence);
                }

                if (times.size() >= 4) {
                    double mean = times.stream().mapToInt(Integer::intValue).average().orElse(0.0);
                    if (mean > 0.0) {
                        double sqSum = times.stream().mapToDouble(t -> {
                            double d = t - mean;
                            return d * d;
                        }).sum();
                        double std = Math.sqrt(sqSum / times.size());
                        double cv = std / mean;
                        if (cv < 0.05) {
                            String evidence = objectMapper.writeValueAsString(Map.of(
                                    "meanMs", mean,
                                    "stdDevMs", std,
                                    "cv", cv,
                                    "samples", times
                            ));
                            antiCheatMapper.insertIgnore(ev.battleId(), pt.userId(), "LOW_VARIANCE_SCRIPT", "INFO", evidence);
                        }
                    }
                }
            }
        }
        ack.acknowledge();
        log.debug("Anti-cheat telemetry processed battleId={}", ev.battleId());
    }
}
