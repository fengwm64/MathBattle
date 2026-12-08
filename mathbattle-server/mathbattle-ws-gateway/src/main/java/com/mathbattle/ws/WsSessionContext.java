package com.mathbattle.ws;

import com.mathbattle.domain.user.ClientCapability;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.handler.codec.http.websocketx.CloseWebSocketFrame;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;

import java.util.Objects;
import java.util.Set;

public final class WsSessionContext {
    private final String connId;
    private final Channel channel;

    private volatile boolean authenticated;
    private volatile long userId;
    private volatile String sessionGen;
    private volatile String capabilityRev;
    private volatile long runtimeGen;
    private volatile Set<ClientCapability> capabilities = Set.of(ClientCapability.HANDWRITING_17);

    public WsSessionContext(String connId, Channel channel) {
        this.connId = Objects.requireNonNull(connId, "connId");
        this.channel = Objects.requireNonNull(channel, "channel");
    }

    public String connId() {
        return connId;
    }

    public Channel channel() {
        return channel;
    }

    public boolean isAuthenticated() {
        return authenticated;
    }

    public long userId() {
        return userId;
    }

    public String sessionGen() {
        return sessionGen;
    }

    public String capabilityRev() {
        return capabilityRev;
    }

    public long runtimeGen() {
        return runtimeGen;
    }

    public Set<ClientCapability> capabilities() {
        return capabilities;
    }

    public void markAuthenticated(long userId, String sessionGen, String capabilityRev,
                                  long runtimeGen, Set<ClientCapability> capabilities) {
        this.userId = userId;
        this.sessionGen = sessionGen;
        this.capabilityRev = capabilityRev;
        this.runtimeGen = runtimeGen;
        this.capabilities = capabilities == null || capabilities.isEmpty()
                ? Set.of(ClientCapability.HANDWRITING_17)
                : Set.copyOf(capabilities);
        this.authenticated = true;
    }

    public boolean sendText(String json) {
        if (!channel.isActive() || !channel.isWritable()) {
            return false;
        }
        channel.writeAndFlush(new TextWebSocketFrame(json));
        return true;
    }

    public void sendAndClose(String json) {
        if (!channel.isActive()) {
            return;
        }
        if (json != null && !json.isEmpty()) {
            channel.write(new TextWebSocketFrame(json));
            channel.writeAndFlush(new CloseWebSocketFrame()).addListener(ChannelFutureListener.CLOSE);
        } else {
            channel.writeAndFlush(new CloseWebSocketFrame()).addListener(ChannelFutureListener.CLOSE);
        }
    }
}
