package com.mathbattle.ws;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.codec.TooLongFrameException;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketFrame;
import io.netty.handler.timeout.IdleState;
import io.netty.handler.timeout.IdleStateEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.Executor;

public final class WsChannelHandler extends SimpleChannelInboundHandler<WebSocketFrame> {
    private static final Logger log = LoggerFactory.getLogger(WsChannelHandler.class);
    public static final int MAX_FRAME_BYTES = 8192;
    public static final int MAILBOX_CAPACITY = 32;

    private final WsConnectionRegistry registry;
    private final WsInboundDispatcher dispatcher;
    private final InboundRateLimiter rateLimiter;
    private final BoundedSerialMailbox mailbox;
    private final Executor fallbackExecutor;

    private WsSessionContext sessionCtx;

    public WsChannelHandler(
            WsConnectionRegistry registry,
            WsInboundDispatcher dispatcher,
            int maxFramesPerSec,
            Executor virtualThreadExecutor
    ) {
        this.registry = registry;
        this.dispatcher = dispatcher;
        this.rateLimiter = new InboundRateLimiter(maxFramesPerSec);
        this.mailbox = new BoundedSerialMailbox(MAILBOX_CAPACITY, virtualThreadExecutor);
        this.fallbackExecutor = virtualThreadExecutor;
    }

    @Override
    public void channelActive(ChannelHandlerContext ctx) throws Exception {
        String connId = UUID.randomUUID().toString().replace("-", "");
        this.sessionCtx = new WsSessionContext(connId, ctx.channel());
        registry.register(this.sessionCtx);
        super.channelActive(ctx);
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, WebSocketFrame frame) {
        if (!(frame instanceof TextWebSocketFrame textFrame)) {
            return;
        }
        String text = textFrame.text();
        if (text.getBytes(StandardCharsets.UTF_8).length > MAX_FRAME_BYTES) {
            sessionCtx.sendAndClose(dispatcher.buildFrameTooLargeErrorJson());
            return;
        }
        if (!rateLimiter.tryAcquire(System.currentTimeMillis())) {
            sessionCtx.sendText(dispatcher.buildRateLimitErrorJson());
            return;
        }
        boolean enqueued = mailbox.offer(() -> dispatcher.onTextFrame(sessionCtx, text));
        if (!enqueued) {
            sessionCtx.sendText(dispatcher.buildRateLimitErrorJson());
        }
    }

    @Override
    public void userEventTriggered(ChannelHandlerContext ctx, Object evt) throws Exception {
        if (evt instanceof IdleStateEvent idle && idle.state() == IdleState.READER_IDLE) {
            ctx.close();
            return;
        }
        super.userEventTriggered(ctx, evt);
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) throws Exception {
        if (sessionCtx != null) {
            registry.unregister(sessionCtx.connId());
            final WsSessionContext captured = sessionCtx;
            boolean accepted = mailbox.offer(() -> dispatcher.onDisconnect(captured));
            mailbox.close();
            if (!accepted) {
                fallbackExecutor.execute(() -> dispatcher.onDisconnect(captured));
            }
        } else {
            mailbox.close();
        }
        super.channelInactive(ctx);
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        if (cause instanceof TooLongFrameException) {
            if (sessionCtx != null) {
                sessionCtx.sendAndClose(dispatcher.buildFrameTooLargeErrorJson());
            } else {
                ctx.close();
            }
            return;
        }
        log.debug("Closing WS connection due to transport error: {}", cause.getMessage());
        ctx.close();
    }
}
