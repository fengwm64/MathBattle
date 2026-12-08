package com.mathbattle.ws;

import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.WriteBufferWaterMark;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler;
import io.netty.handler.timeout.IdleStateHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetSocketAddress;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Netty 4.1 main-sub Reactor WebSocket server with backpressure watermarks and virtual-thread dispatch.
 */
public final class NettyWsServer {
    private static final Logger log = LoggerFactory.getLogger(NettyWsServer.class);
    private static final int READER_IDLE_SEC = 45;

    private final int configuredPort;
    private final int maxFramesPerSec;
    private final WsConnectionRegistry registry;
    private final WsInboundDispatcher dispatcher;

    private EventLoopGroup bossGroup;
    private EventLoopGroup workerGroup;
    private ExecutorService virtualExecutor;
    private Channel serverChannel;
    private volatile int actualBoundPort = -1;

    public NettyWsServer(
            int configuredPort,
            int maxFramesPerSec,
            WsConnectionRegistry registry,
            WsInboundDispatcher dispatcher
    ) {
        this.configuredPort = configuredPort;
        this.maxFramesPerSec = maxFramesPerSec;
        this.registry = registry;
        this.dispatcher = dispatcher;
    }

    public synchronized void start() {
        if (serverChannel != null && serverChannel.isActive()) {
            return;
        }
        bossGroup = new NioEventLoopGroup(1);
        workerGroup = new NioEventLoopGroup();
        virtualExecutor = Executors.newVirtualThreadPerTaskExecutor();

        ServerBootstrap bootstrap = new ServerBootstrap();
        bootstrap.group(bossGroup, workerGroup)
                .channel(NioServerSocketChannel.class)
                .option(ChannelOption.SO_BACKLOG, 1024)
                .childOption(ChannelOption.TCP_NODELAY, true)
                .childOption(ChannelOption.SO_KEEPALIVE, true)
                .childOption(ChannelOption.WRITE_BUFFER_WATER_MARK, new WriteBufferWaterMark(32 * 1024, 64 * 1024))
                .childHandler(new ChannelInitializer<SocketChannel>() {
                    @Override
                    protected void initChannel(SocketChannel ch) {
                        ChannelPipeline p = ch.pipeline();
                        p.addLast(new HttpServerCodec());
                        p.addLast(new HttpObjectAggregator(65536));
                        p.addLast(new IdleStateHandler(READER_IDLE_SEC, 0, 0));
                        // Allow up to 16KB at frame codec so WsChannelHandler can enforce strict 8KB JSON error & close cleanly
                        p.addLast(new WebSocketServerProtocolHandler("/ws", null, true, 16384));
                        p.addLast(new WsChannelHandler(registry, dispatcher, maxFramesPerSec, virtualExecutor));
                    }
                });

        try {
            var bindFuture = bootstrap.bind(configuredPort).sync();
            serverChannel = bindFuture.channel();
            actualBoundPort = ((InetSocketAddress) serverChannel.localAddress()).getPort();
            log.info("Netty WebSocket Gateway listening on port {} path=/ws", actualBoundPort);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while binding Netty WS port " + configuredPort, e);
        }
    }

    public int boundPort() {
        return actualBoundPort;
    }

    public synchronized void stop() {
        try {
            if (serverChannel != null) {
                serverChannel.close().syncUninterruptibly();
                serverChannel = null;
            }
        } finally {
            if (bossGroup != null) {
                bossGroup.shutdownGracefully(0, 2, TimeUnit.SECONDS).syncUninterruptibly();
                bossGroup = null;
            }
            if (workerGroup != null) {
                workerGroup.shutdownGracefully(0, 2, TimeUnit.SECONDS).syncUninterruptibly();
                workerGroup = null;
            }
            if (virtualExecutor != null) {
                virtualExecutor.shutdown();
                virtualExecutor = null;
            }
            actualBoundPort = -1;
        }
    }
}
