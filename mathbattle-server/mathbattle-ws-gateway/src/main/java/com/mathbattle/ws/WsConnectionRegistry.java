package com.mathbattle.ws;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class WsConnectionRegistry {
    private final ConcurrentHashMap<String, WsSessionContext> byConnId = new ConcurrentHashMap<>();

    public void register(WsSessionContext ctx) {
        byConnId.put(ctx.connId(), ctx);
    }

    public void unregister(String connId) {
        byConnId.remove(connId);
    }

    public Optional<WsSessionContext> find(String connId) {
        return Optional.ofNullable(byConnId.get(connId));
    }

    public boolean sendToConnection(String connId, String json) {
        WsSessionContext ctx = byConnId.get(connId);
        return ctx != null && ctx.sendText(json);
    }

    public void kickConnection(String connId, String kickEnvelopeJson) {
        WsSessionContext ctx = byConnId.remove(connId);
        if (ctx != null) {
            ctx.sendAndClose(kickEnvelopeJson);
        }
    }

    public int activeCount() {
        return byConnId.size();
    }
}
