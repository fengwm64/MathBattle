package com.mathbattle.infra.metrics;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.distribution.HistogramSnapshot;
import io.micrometer.core.instrument.distribution.ValueAtPercentile;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Component
public class BattleMetrics {

    public record TimerSnapshot(
            long count,
            double p50Ms,
            double p95Ms,
            double p99Ms,
            double maxMs
    ) {
    }

    private final Timer answerLatency;
    private final Timer matchAdmitLatency;
    private final Timer timerLag;
    private final Timer settlementAge;
    private final Timer projectionLag;

    public BattleMetrics(ObjectProvider<MeterRegistry> registryProvider) {
        MeterRegistry registry = registryProvider != null ? registryProvider.getIfAvailable() : null;
        if (registry == null) {
            registry = new SimpleMeterRegistry();
        }
        this.answerLatency = registerTimer(registry, "mathbattle.battle.answer.latency");
        this.matchAdmitLatency = registerTimer(registry, "mathbattle.match.admit.latency");
        this.timerLag = registerTimer(registry, "mathbattle.timer.lag");
        this.settlementAge = registerTimer(registry, "mathbattle.settlement.age");
        this.projectionLag = registerTimer(registry, "mathbattle.projection.lag");
    }

    private static Timer registerTimer(MeterRegistry registry, String name) {
        return Timer.builder(name)
                .publishPercentiles(0.5, 0.95, 0.99)
                .register(registry);
    }

    public void recordAnswerLatencyNanos(long nanos) {
        answerLatency.record(Math.max(0L, nanos), TimeUnit.NANOSECONDS);
    }

    public void recordMatchAdmitLatencyNanos(long nanos) {
        matchAdmitLatency.record(Math.max(0L, nanos), TimeUnit.NANOSECONDS);
    }

    public void recordTimerLagMs(long lagMs) {
        timerLag.record(Math.max(0L, lagMs), TimeUnit.MILLISECONDS);
    }

    public void recordSettlementAgeMs(long ageMs) {
        settlementAge.record(Math.max(0L, ageMs), TimeUnit.MILLISECONDS);
    }

    public void recordProjectionLagMs(long lagMs) {
        projectionLag.record(Math.max(0L, lagMs), TimeUnit.MILLISECONDS);
    }

    public Map<String, TimerSnapshot> snapshot() {
        Map<String, TimerSnapshot> map = new LinkedHashMap<>();
        map.put("answerLatencyMs", toSnapshot(answerLatency));
        map.put("matchAdmitLatencyMs", toSnapshot(matchAdmitLatency));
        map.put("timerLagMs", toSnapshot(timerLag));
        map.put("settlementAgeMs", toSnapshot(settlementAge));
        map.put("projectionLagMs", toSnapshot(projectionLag));
        return map;
    }

    private static TimerSnapshot toSnapshot(Timer timer) {
        HistogramSnapshot hs = timer.takeSnapshot();
        double p50 = 0.0;
        double p95 = 0.0;
        double p99 = 0.0;
        for (ValueAtPercentile v : hs.percentileValues()) {
            double pct = v.percentile();
            double ms = v.value(TimeUnit.MILLISECONDS);
            if (Math.abs(pct - 0.50) < 0.001) p50 = ms;
            else if (Math.abs(pct - 0.95) < 0.001) p95 = ms;
            else if (Math.abs(pct - 0.99) < 0.001) p99 = ms;
        }
        return new TimerSnapshot(hs.count(), p50, p95, p99, hs.max(TimeUnit.MILLISECONDS));
    }
}
