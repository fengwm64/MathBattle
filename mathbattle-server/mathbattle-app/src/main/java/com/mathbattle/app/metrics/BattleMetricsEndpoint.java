package com.mathbattle.app.metrics;

import com.mathbattle.app.ws.WsGatewayLifecycle;
import com.mathbattle.infra.metrics.BattleMetrics;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

@Component
@Endpoint(id = "battlemetrics")
public class BattleMetricsEndpoint {
    private final BattleMetrics battleMetrics;
    private final ObjectProvider<WsGatewayLifecycle> wsGatewayProvider;

    public BattleMetricsEndpoint(
            BattleMetrics battleMetrics,
            ObjectProvider<WsGatewayLifecycle> wsGatewayProvider,
            ObjectProvider<MeterRegistry> registryProvider
    ) {
        this.battleMetrics = battleMetrics;
        this.wsGatewayProvider = wsGatewayProvider;
        MeterRegistry registry = registryProvider.getIfAvailable();
        if (registry != null) {
            Gauge.builder("mathbattle.ws.connections.active", this, BattleMetricsEndpoint::activeConnections)
                    .register(registry);
        }
    }

    public int activeConnections() {
        WsGatewayLifecycle gw = wsGatewayProvider.getIfAvailable();
        return gw != null ? gw.activeConnections() : 0;
    }

    @ReadOperation
    public Map<String, Object> read() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("activeWsConnections", activeConnections());
        out.put("timers", battleMetrics.snapshot());
        return out;
    }
}
