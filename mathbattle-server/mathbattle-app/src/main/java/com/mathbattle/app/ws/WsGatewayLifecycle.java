package com.mathbattle.app.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mathbattle.infra.battle.RedisKeys;
import com.mathbattle.infra.battle.RedisPubSubDeliveryAdapter;
import com.mathbattle.infra.battle.RedisPubSubDeliveryAdapter.RoutedFrame;
import com.mathbattle.infra.config.MathBattleProperties;
import com.mathbattle.ws.NettyWsServer;
import com.mathbattle.ws.WsConnectionRegistry;
import com.mathbattle.ws.WsInboundDispatcher;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

@Component
@ConditionalOnProperty(name = "mathbattle.ws.enabled", havingValue = "true")
public class WsGatewayLifecycle {
    private static final Logger log = LoggerFactory.getLogger(WsGatewayLifecycle.class);

    private final WsConnectionRegistry registry = new WsConnectionRegistry();
    private final NettyWsServer nettyServer;
    private final RedisMessageListenerContainer pubSubContainer;
    private final RedisPubSubDeliveryAdapter deliveryAdapter;
    private final ObjectMapper objectMapper;
    private final String nodeId;

    public WsGatewayLifecycle(
            MathBattleProperties props,
            WsInboundDispatcher dispatcher,
            RedisPubSubDeliveryAdapter deliveryAdapter,
            RedisConnectionFactory redisConnectionFactory,
            ObjectMapper objectMapper
    ) {
        int port = props.ws() != null ? props.ws().port() : 8081;
        int maxFps = (props.ws() != null && props.ws().maxFramesPerSec() > 0) ? props.ws().maxFramesPerSec() : 5;
        this.nodeId = (props.nodeId() != null && !props.nodeId().isBlank()) ? props.nodeId() : "node-1";
        this.deliveryAdapter = deliveryAdapter;
        this.objectMapper = objectMapper;
        this.nettyServer = new NettyWsServer(port, maxFps, registry, dispatcher);

        this.pubSubContainer = new RedisMessageListenerContainer();
        this.pubSubContainer.setConnectionFactory(redisConnectionFactory);
        this.pubSubContainer.addMessageListener(
                (message, pattern) -> handlePubSubMessage(message.getBody()),
                new ChannelTopic(RedisKeys.wsNodeChannel(this.nodeId))
        );
    }

    @EventListener(ApplicationReadyEvent.class)
    public synchronized void start() {
        deliveryAdapter.registerLocalHandler(this::routeFrameToLocalRegistry);
        pubSubContainer.afterPropertiesSet();
        pubSubContainer.start();
        nettyServer.start();
    }

    @PreDestroy
    public synchronized void stop() {
        try {
            nettyServer.stop();
        } finally {
            try {
                pubSubContainer.stop();
                pubSubContainer.destroy();
            } catch (Exception e) {
                log.warn("Failed to cleanly stop Redis PubSub container", e);
            }
        }
    }

    public int getBoundPort() {
        return nettyServer.boundPort();
    }

    public WsConnectionRegistry getRegistry() {
        return registry;
    }

    public int activeConnections() {
        return registry.activeCount();
    }

    private void handlePubSubMessage(byte[] body) {
        try {
            String json = new String(body, StandardCharsets.UTF_8);
            RoutedFrame frame = objectMapper.readValue(json, RoutedFrame.class);
            routeFrameToLocalRegistry(frame);
        } catch (Exception e) {
            log.warn("Failed to process Redis Pub/Sub routed frame", e);
        }
    }

    private void routeFrameToLocalRegistry(RoutedFrame frame) {
        if (frame == null || frame.connId() == null || frame.connId().isBlank()) {
            return;
        }
        String env = frame.envelopeJson();
        if (env != null && env.contains("\"type\":\"KICKED\"")) {
            registry.kickConnection(frame.connId(), env);
        } else {
            registry.sendToConnection(frame.connId(), env);
        }
    }
}
