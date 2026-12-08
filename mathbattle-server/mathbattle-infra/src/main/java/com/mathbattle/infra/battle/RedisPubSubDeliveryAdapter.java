package com.mathbattle.infra.battle;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mathbattle.domain.port.MessageDeliveryPort;
import com.mathbattle.domain.port.RuntimeMetaPort;
import com.mathbattle.infra.config.MathBattleProperties;
import io.lettuce.core.KeyValue;
import io.lettuce.core.RedisFuture;
import io.lettuce.core.cluster.api.async.RedisClusterAsyncCommands;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

@Component
public class RedisPubSubDeliveryAdapter implements MessageDeliveryPort {
    private static final Logger log = LoggerFactory.getLogger(RedisPubSubDeliveryAdapter.class);

    public record RoutedFrame(String nodeId, String connId, long userId, String envelopeJson) {
    }

    @FunctionalInterface
    public interface LocalFrameHandler {
        void onFrame(RoutedFrame frame);
    }

    private final RuntimeMetaPort runtimeMeta;
    private final RedisSessionRegistryAdapter sessionRegistry;
    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final MathBattleProperties props;
    private final List<LocalFrameHandler> localHandlers = new CopyOnWriteArrayList<>();

    public RedisPubSubDeliveryAdapter(
            RuntimeMetaPort runtimeMeta,
            RedisSessionRegistryAdapter sessionRegistry,
            StringRedisTemplate redis,
            ObjectMapper objectMapper,
            MathBattleProperties props
    ) {
        this.runtimeMeta = runtimeMeta;
        this.sessionRegistry = sessionRegistry;
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.props = props;
    }

    public void registerLocalHandler(LocalFrameHandler handler) {
        localHandlers.add(handler);
    }

    public record PendingDelivery(long userId, String envelopeJson) {
    }

    @Override
    public void sendToUser(long userId, String envelopeJson) {
        if (userId <= 0L) {
            return;
        }
        sendBatch(List.of(new PendingDelivery(userId, envelopeJson)));
    }

    public void sendBatch(List<PendingDelivery> deliveries) {
        if (deliveries == null || deliveries.isEmpty()) {
            return;
        }
        try {
            long gen = runtimeMeta.current().runtimeGeneration();
            List<Long> distinctUserIds = new ArrayList<>();
            for (PendingDelivery d : deliveries) {
                if (d.userId() > 0L && !distinctUserIds.contains(d.userId())) {
                    distinctUserIds.add(d.userId());
                }
            }
            if (distinctUserIds.isEmpty()) {
                return;
            }

            Map<Long, String[]> routes = lookupRoutes(gen, distinctUserIds);
            for (PendingDelivery d : deliveries) {
                if (d.userId() <= 0L) continue;
                String[] rc = routes.get(d.userId());
                if (rc != null) {
                    dispatch(new RoutedFrame(rc[0], rc[1], d.userId(), d.envelopeJson()));
                }
            }
        } catch (Exception e) {
            log.warn("Best-effort sendBatch failed for {} deliveries", deliveries.size(), e);
        }
    }

    private Map<Long, String[]> lookupRoutes(long gen, List<Long> distinctUserIds) {
        Map<Long, String[]> routes = new LinkedHashMap<>();
        if (distinctUserIds.size() == 1) {
            putRouteFromMultiGet(gen, distinctUserIds.get(0), routes);
            return routes;
        }

        byte[] nodeField = "nodeId".getBytes(StandardCharsets.UTF_8);
        byte[] connField = "connId".getBytes(StandardCharsets.UTF_8);
        Map<Long, String[]> asyncRoutes = redis.execute((RedisCallback<Map<Long, String[]>>) conn -> {
            Object nativeConn = conn.getNativeConnection();
            if (!(nativeConn instanceof RedisClusterAsyncCommands<?, ?> rawAsync)) {
                return null;
            }
            @SuppressWarnings("unchecked")
            RedisClusterAsyncCommands<byte[], byte[]> async =
                    (RedisClusterAsyncCommands<byte[], byte[]>) rawAsync;
            List<RedisFuture<List<KeyValue<byte[], byte[]>>>> futures = new ArrayList<>(distinctUserIds.size());
            for (Long uid : distinctUserIds) {
                byte[] key = RedisKeys.sessInfo(gen, uid).getBytes(StandardCharsets.UTF_8);
                futures.add(async.hmget(key, nodeField, connField));
            }
            Map<Long, String[]> out = new LinkedHashMap<>();
            try {
                for (int i = 0; i < distinctUserIds.size(); i++) {
                    List<KeyValue<byte[], byte[]>> kvs = futures.get(i).get(5, TimeUnit.SECONDS);
                    if (kvs != null && kvs.size() >= 2) {
                        KeyValue<byte[], byte[]> nKv = kvs.get(0);
                        KeyValue<byte[], byte[]> cKv = kvs.get(1);
                        String nodeId = (nKv != null && nKv.hasValue() && nKv.getValue() != null)
                                ? new String(nKv.getValue(), StandardCharsets.UTF_8) : "";
                        String connId = (cKv != null && cKv.hasValue() && cKv.getValue() != null)
                                ? new String(cKv.getValue(), StandardCharsets.UTF_8) : "";
                        if (!nodeId.isBlank() && !connId.isBlank()) {
                            out.put(distinctUserIds.get(i), new String[]{nodeId, connId});
                        }
                    }
                }
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted reading WS session routes", ie);
            } catch (Exception e) {
                throw new IllegalStateException("Failed reading WS session routes", e);
            }
            return out;
        });
        if (asyncRoutes != null) {
            return asyncRoutes;
        }
        for (Long uid : distinctUserIds) {
            putRouteFromMultiGet(gen, uid, routes);
        }
        return routes;
    }

    private void putRouteFromMultiGet(long gen, long uid, Map<Long, String[]> routes) {
        List<Object> vals = redis.opsForHash().multiGet(RedisKeys.sessInfo(gen, uid), List.of("nodeId", "connId"));
        if (vals != null && vals.size() >= 2) {
            String nodeId = vals.get(0) != null ? String.valueOf(vals.get(0)) : "";
            String connId = vals.get(1) != null ? String.valueOf(vals.get(1)) : "";
            if (!nodeId.isBlank() && !connId.isBlank()) {
                routes.put(uid, new String[]{nodeId, connId});
            }
        }
    }

    @Override
    public void kickConnection(String nodeId, String connId, String envelopeJson) {
        if (nodeId == null || nodeId.isBlank() || connId == null || connId.isBlank()) {
            return;
        }
        try {
            dispatch(new RoutedFrame(nodeId, connId, 0L, envelopeJson));
        } catch (Exception e) {
            log.warn("Best-effort kickConnection failed node={} conn={}", nodeId, connId, e);
        }
    }

    private void dispatch(RoutedFrame frame) throws Exception {
        String localNodeId = props.nodeId() != null ? props.nodeId() : "node-1";
        if (localNodeId.equals(frame.nodeId()) && !localHandlers.isEmpty()) {
            for (LocalFrameHandler h : localHandlers) {
                h.onFrame(frame);
            }
            return;
        }
        String payload = objectMapper.writeValueAsString(frame);
        redis.convertAndSend(RedisKeys.wsNodeChannel(frame.nodeId()), payload);
    }
}
