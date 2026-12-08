package com.mathbattle.ws;

public interface WsInboundDispatcher {

    void onTextFrame(WsSessionContext ctx, String text);

    void onDisconnect(WsSessionContext ctx);

    String buildRateLimitErrorJson();

    String buildFrameTooLargeErrorJson();
}
