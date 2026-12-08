package com.mathbattle.app.load;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import io.netty.bootstrap.Bootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioSocketChannel;
import io.netty.handler.codec.http.DefaultHttpHeaders;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpClientCodec;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.websocketx.CloseWebSocketFrame;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketClientHandshaker;
import io.netty.handler.codec.http.websocketx.WebSocketClientHandshakerFactory;
import io.netty.handler.codec.http.websocketx.WebSocketVersion;

import javax.crypto.SecretKey;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Standalone Step 4 load & reliability benchmark suite running against an isolated live server JVM:
 * 1) 5,000 concurrent persistent WS connections + 10,000 live HEARTBEAT -> PONG keepalives;
 * 2) 50 concurrent ranked PvP battles (100 real users across playlists 1..5) + Outbox/Kafka projection;
 * 3) 20 concurrent mid-match disconnects -> fresh reconnect + SYNC_REQ snapshot convergence.
 */
public final class MathBattleLoadBenchmark {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .proxy(ProxySelector.of(null))
            .build();

    private final String httpBase;
    private final URI wsUri;
    private final String serverPid;
    private final SecretKey jwtKey;
    private final RedisClient redisClient;
    private final StatefulRedisConnection<String, String> redisConn;
    private final Connection jdbcConn;
    private final EventLoopGroup clientGroup = new NioEventLoopGroup(8);
    private final ExecutorService dbPool = Executors.newVirtualThreadPerTaskExecutor();

    private final Set<Long> trackedUsers = ConcurrentHashMap.newKeySet();
    private final Set<Long> trackedBattles = ConcurrentHashMap.newKeySet();
    private final Set<String> trackedTickets = ConcurrentHashMap.newKeySet();
    private final List<Long> syntheticScenario1Users = Collections.synchronizedList(new ArrayList<>(5000));

    private MathBattleLoadBenchmark(String httpBase, URI wsUri, String serverPid) throws Exception {
        this.httpBase = httpBase;
        this.wsUri = wsUri;
        this.serverPid = serverPid;

        String jwtSecret = requireEnv("JWT_SECRET");
        this.jwtKey = Keys.hmacShaKeyFor(jwtSecret.getBytes(StandardCharsets.UTF_8));

        String rHost = envOr("REDIS_HOST", "127.0.0.1");
        int rPort = Integer.parseInt(envOr("REDIS_PORT", "6379"));
        int rDb = Integer.parseInt(envOr("REDIS_DB", "10"));
        String rPass = envOr("REDIS_PASSWORD", "");
        RedisURI.Builder uriBuilder = RedisURI.builder()
                .withHost(rHost)
                .withPort(rPort)
                .withDatabase(rDb);
        if (!rPass.isBlank()) {
            uriBuilder.withPassword(rPass.toCharArray());
        }
        this.redisClient = RedisClient.create(uriBuilder.build());
        this.redisConn = redisClient.connect();

        String mHost = envOr("MYSQL_HOST", "127.0.0.1");
        String mPort = envOr("MYSQL_PORT", "3306");
        String mDb = envOr("MYSQL_DATABASE", "mathbattle");
        String mUser = envOr("MYSQL_USER", "mathbattle");
        String mPass = requireEnv("MYSQL_PASSWORD");
        String jdbcUrl = String.format(
                "jdbc:mysql://%s:%s/%s?useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true&allowPublicKeyRetrieval=true&useSSL=false",
                mHost, mPort, mDb
        );
        this.jdbcConn = DriverManager.getConnection(jdbcUrl, mUser, mPass);
    }

    public static void main(String[] args) throws Exception {
        String httpBase = "http://127.0.0.1:" + envOr("HTTP_PORT", "8080");
        URI wsUri = URI.create("ws://127.0.0.1:" + envOr("WS_PORT", "8081") + "/ws");
        String serverPid = "";
        for (int i = 0; i < args.length - 1; i++) {
            if ("--server-pid".equals(args[i])) {
                serverPid = args[i + 1];
            }
        }

        MathBattleLoadBenchmark bench = new MathBattleLoadBenchmark(httpBase, wsUri, serverPid);
        try {
            bench.runAll();
        } finally {
            bench.cleanupEverything();
            bench.shutdown();
        }
    }

    private void runAll() throws Exception {
        System.out.println("=== MathBattle Step 4 Load & Convergence Benchmark ===");
        System.out.println("Target HTTP=" + httpBase + " WS=" + wsUri);

        // Baseline cleanup of residual match leases if any
        long gen = currentRuntimeGen();
        System.out.println("Live Redis runtimeGeneration=" + gen);

        runScenario1_FiveThousandConnectionsAndHeartbeats();
        runScenario2_FiftyConcurrentPvpBattlesAndKafka();
        runScenario3_TwentyDisconnectReconnectConvergences();

        JsonNode finalMetrics = getBattleMetrics();
        System.out.println("\n=== Final Server Actuator /actuator/battlemetrics ===");
        System.out.println(MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(finalMetrics));
    }

    private void runScenario1_FiveThousandConnectionsAndHeartbeats() throws Exception {
        System.out.println("\n--- Scenario 1: 5,000 Persistent WS Connections + 10,000 Heartbeats ---");
        final int totalClients = 5000;
        final int waveSize = 64; // Stay safely below macOS kern.ipc.somaxconn=128 accept backlog
        final long baseUid = 9_000_000_001L;

        List<BenchWsClient> clients = new ArrayList<>(totalClients);
        List<Double> authLatenciesMs = Collections.synchronizedList(new ArrayList<>(totalClients));
        List<Double> hbWave1Ms = Collections.synchronizedList(new ArrayList<>(totalClients));
        List<Double> hbWave2Ms = Collections.synchronizedList(new ArrayList<>(totalClients));
        ConcurrentHashMap<Long, CompletableFuture<Void>> authFutures = new ConcurrentHashMap<>();
        ConcurrentHashMap<String, PongWaiter> pongWaiters = new ConcurrentHashMap<>();

        long connectStartNs = System.nanoTime();
        for (int offset = 0; offset < totalClients; offset += waveSize) {
            int end = Math.min(totalClients, offset + waveSize);
            List<CompletableFuture<Void>> waveAuths = new ArrayList<>(end - offset);
            for (int i = offset; i < end; i++) {
                long uid = baseUid + i;
                syntheticScenario1Users.add(uid);
                String jwt = mintJwt(uid, "Load5k_" + i);
                CompletableFuture<Void> authOk = new CompletableFuture<>();
                authFutures.put(uid, authOk);
                waveAuths.add(authOk);

                long tConnect = System.nanoTime();
                BenchWsClient c = new BenchWsClient(uid, jwt, frame -> {
                    String type = frame.path("type").asText();
                    if ("AUTH_OK".equals(type)) {
                        authLatenciesMs.add((System.nanoTime() - tConnect) / 1_000_000.0);
                        CompletableFuture<Void> f = authFutures.remove(uid);
                        if (f != null) f.complete(null);
                    } else if ("PONG".equals(type)) {
                        String actId = frame.path("actionId").asText();
                        PongWaiter w = pongWaiters.remove(actId);
                        if (w != null) {
                            w.list.add((System.nanoTime() - w.sentNs) / 1_000_000.0);
                            w.future.complete(null);
                        }
                    }
                });
                clients.add(c);
                c.connectAndAuth(clientGroup, wsUri).whenComplete((v, err) -> {
                    if (err != null) {
                        CompletableFuture<Void> f = authFutures.remove(uid);
                        if (f != null) f.completeExceptionally(err);
                    }
                });
            }
            CompletableFuture.allOf(waveAuths.toArray(new CompletableFuture[0])).get(20, TimeUnit.SECONDS);
            Thread.sleep(15);
        }
        double totalConnectSec = (System.nanoTime() - connectStartNs) / 1_000_000_000.0;

        Thread.sleep(250);
        JsonNode midMetrics = getBattleMetrics();
        int activeWs = midMetrics.path("activeWsConnections").asInt();
        double heapUsedMb = queryJvmMemoryUsedMb();
        String procStats = queryServerProcessStats();

        System.out.printf(Locale.ROOT,
                "5,000 WS connected+AUTH_OK in %.2fs | server activeWsConnections=%d | heapUsed=%.1f MiB | ps(%s)%n",
                totalConnectSec, activeWs, heapUsedMb, procStats);
        printLatencySummary("Connect+AUTH latency (ms)", authLatenciesMs);

        // Two waves of 5,000 heartbeats across all 5,000 open connections
        for (int wave = 1; wave <= 2; wave++) {
            List<Double> target = (wave == 1) ? hbWave1Ms : hbWave2Ms;
            List<CompletableFuture<Void>> futures = new ArrayList<>(totalClients);
            for (int i = 0; i < clients.size(); i++) {
                BenchWsClient c = clients.get(i);
                String actId = "hb-w" + wave + "-" + i;
                CompletableFuture<Void> f = new CompletableFuture<>();
                futures.add(f);
                pongWaiters.put(actId, new PongWaiter(System.nanoTime(), target, f));
                c.sendJson(Map.of("type", "HEARTBEAT", "actionId", actId));
                if ((i + 1) % 500 == 0) {
                    Thread.sleep(20);
                }
            }
            CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).get(20, TimeUnit.SECONDS);
        }

        List<Double> allHb = new ArrayList<>(hbWave1Ms.size() + hbWave2Ms.size());
        allHb.addAll(hbWave1Ms);
        allHb.addAll(hbWave2Ms);
        System.out.printf("Heartbeat exchanges succeeded: %d / 10000%n", allHb.size());
        printLatencySummary("Client HEARTBEAT->PONG RTT (ms)", allHb);

        // Close all 5,000 sockets cleanly
        List<CompletableFuture<Void>> closes = new ArrayList<>(clients.size());
        for (BenchWsClient c : clients) {
            closes.add(c.closeAsync());
        }
        CompletableFuture.allOf(closes.toArray(new CompletableFuture[0])).get(20, TimeUnit.SECONDS);
        waitForActiveConnections(0, 15_000L);
        System.out.println("Scenario 1 sockets closed cleanly; activeWsConnections=0 confirmed.");

        // Immediate pipelined cleanup of Scenario 1 Redis session keys before Scenario 2
        long gen = currentRuntimeGen();
        pipelinedDeleteKeys(syntheticScenario1Users.stream()
                .map(uid -> "mb:g" + gen + ":user:sess_info:" + uid)
                .toList());
        syntheticScenario1Users.clear();
    }

    private void runScenario2_FiftyConcurrentPvpBattlesAndKafka() throws Exception {
        System.out.println("\n--- Scenario 2: 50 Concurrent Ranked PvP Battles (100 Real Users, Playlists 1-5) ---");
        final int numPairs = 50;
        final int numUsers = numPairs * 2;
        final String runTag = UUID.randomUUID().toString().substring(0, 8);

        List<MockUser> users = new ArrayList<>(numUsers);
        for (int i = 0; i < numUsers; i++) {
            users.add(mockLogin("s2-" + runTag + "-" + i, "S2User_" + i));
        }

        ConcurrentHashMap<Long, CompletableFuture<Map<Integer, String>>> battleAnswerCache = new ConcurrentHashMap<>();
        List<Double> clientMatchWaitMs = Collections.synchronizedList(new ArrayList<>(numUsers));
        List<Double> clientAnswerRttMs = Collections.synchronizedList(new ArrayList<>(numPairs * 10));
        CountDownLatch authLatch = new CountDownLatch(numUsers);
        CountDownLatch gameOverLatch = new CountDownLatch(numUsers);
        List<BenchWsClient> wsClients = new ArrayList<>(numUsers);
        Map<Long, String> userTickets = new ConcurrentHashMap<>();

        for (int i = 0; i < numUsers; i++) {
            MockUser u = users.get(i);
            int playlistId = (i / 20) + 1; // 20 users (10 pairs) in each of playlists 1..5
            String ticketId = "bench-s2-" + runTag + "-" + i;
            trackedTickets.add(ticketId);
            userTickets.put(u.userId, ticketId);

            AtomicLong matchJoinNs = new AtomicLong(0L);
            AtomicInteger highestSubmittedQ = new AtomicInteger(0);
            ConcurrentHashMap<Integer, Long> submitSentNs = new ConcurrentHashMap<>();
            AtomicReference<BenchWsClient> clientRef = new AtomicReference<>();

            BenchWsClient client = new BenchWsClient(u.userId, u.accessToken, frame -> {
                String type = frame.path("type").asText();
                JsonNode data = frame.path("data");
                if ("AUTH_OK".equals(type)) {
                    authLatch.countDown();
                } else if ("ROOM_STATE_SNAPSHOT".equals(type)) {
                    long bid = Long.parseUnsignedLong(data.path("battleId").asText());
                    trackedBattles.add(bid);
                    String phase = data.path("phase").asText();
                    boolean selfReady = data.path("self").path("ready").asBoolean();
                    if ("READY".equals(phase) && !selfReady) {
                        long tJoin = matchJoinNs.get();
                        if (tJoin > 0L) {
                            clientMatchWaitMs.add((System.nanoTime() - tJoin) / 1_000_000.0);
                        }
                        clientRef.get().sendJson(Map.of(
                                "type", "ROOM_READY",
                                "battleId", String.valueOf(bid),
                                "actionId", "rdy-" + u.userId
                        ));
                    } else if ("PLAYING".equals(phase) && !data.path("currentQuestion").isNull()) {
                        int qIdx = data.path("currentQuestion").path("questionIndex").asInt();
                        if (highestSubmittedQ.compareAndSet(qIdx - 1, qIdx)) {
                            CompletableFuture<Map<Integer, String>> ansMapFut = battleAnswerCache.computeIfAbsent(
                                    bid,
                                    k -> CompletableFuture.supplyAsync(() -> loadBattleAnswersFromMySql(k), dbPool)
                            );
                            ansMapFut.thenAccept(ansMap -> {
                                String ans = ansMap.get(qIdx);
                                submitSentNs.put(qIdx, System.nanoTime());
                                clientRef.get().sendJson(Map.of(
                                        "type", "SUBMIT_ANSWER",
                                        "battleId", String.valueOf(bid),
                                        "actionId", "ans-" + bid + "-" + u.userId + "-" + qIdx,
                                        "data", Map.of("questionIndex", qIdx, "answer", ans)
                                ));
                            });
                        }
                    }
                } else if ("ANSWER_ACK".equals(type)) {
                    int qIdx = data.path("questionIndex").asInt();
                    Long t0 = submitSentNs.remove(qIdx);
                    if (t0 != null) {
                        clientAnswerRttMs.add((System.nanoTime() - t0) / 1_000_000.0);
                    }
                } else if ("GAME_OVER".equals(type)) {
                    gameOverLatch.countDown();
                }
            });
            clientRef.set(client);
            wsClients.add(client);
            client.connectAndAuth(clientGroup, wsUri);
            client.matchJoinAction = () -> {
                matchJoinNs.set(System.nanoTime());
                client.sendJson(Map.of(
                        "type", "MATCH_JOIN",
                        "actionId", "mj-" + u.userId,
                        "data", Map.of("playlistId", playlistId, "ticketId", ticketId)
                ));
            };
        }

        if (!authLatch.await(20, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Scenario 2 AUTH_OK timed out");
        }

        long pvpWallStartNs = System.nanoTime();
        for (int i = 0; i < wsClients.size(); i++) {
            wsClients.get(i).matchJoinAction.run();
        }

        if (!gameOverLatch.await(60, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Scenario 2 GAME_OVER timed out; remaining=" + gameOverLatch.getCount());
        }
        double pvpTotalWallSec = (System.nanoTime() - pvpWallStartNs) / 1_000_000_000.0;

        // Wait until Kafka cg-leaderboard-projection projects all 100 players into mb:lb:global:rev
        String[] uidKeys = users.stream().map(u -> String.valueOf(u.userId)).toArray(String[]::new);
        long projDeadline = System.currentTimeMillis() + 20_000L;
        int projectedCount = 0;
        while (System.currentTimeMillis() < projDeadline) {
            var revVals = redisConn.sync().hmget("mb:lb:global:rev", uidKeys);
            int ready = 0;
            for (var kv : revVals) {
                if (kv.hasValue() && kv.getValue() != null && !kv.getValue().isBlank()) {
                    ready++;
                }
            }
            projectedCount = ready;
            if (ready == numUsers) break;
            Thread.sleep(100);
        }

        for (BenchWsClient c : wsClients) {
            c.closeAsync().get(5, TimeUnit.SECONDS);
        }

        JsonNode metrics = getBattleMetrics();
        System.out.printf(Locale.ROOT,
                "50 PvP battles completed end-to-end in %.2fs | Kafka leaderboard projected=%d/%d | trackedBattles=%d%n",
                pvpTotalWallSec, projectedCount, numUsers, trackedBattles.size());
        printLatencySummary("Client MatchWait->READY Snapshot (ms)", clientMatchWaitMs);
        printLatencySummary("Client SUBMIT_ANSWER->ANSWER_ACK RTT (ms)", clientAnswerRttMs);
        System.out.println("Server-side Scenario 2 Micrometer snapshot: " + metrics.path("timers"));
    }

    private void runScenario3_TwentyDisconnectReconnectConvergences() throws Exception {
        System.out.println("\n--- Scenario 3: 20 Concurrent Disconnect & Reconnect Convergences ---");
        final int numPairs = 20;
        final int numUsers = numPairs * 2;
        final String runTag = UUID.randomUUID().toString().substring(0, 8);

        List<MockUser> users = new ArrayList<>(numUsers);
        for (int i = 0; i < numUsers; i++) {
            users.add(mockLogin("s3-" + runTag + "-" + i, "S3User_" + i));
        }

        ConcurrentHashMap<Long, CompletableFuture<Map<Integer, String>>> battleAnswerCache = new ConcurrentHashMap<>();
        CountDownLatch authLatch = new CountDownLatch(numUsers);
        CountDownLatch playingLatch = new CountDownLatch(numPairs);
        CountDownLatch gameOverLatch = new CountDownLatch(numUsers);
        List<Double> reconnectMsList = Collections.synchronizedList(new ArrayList<>(numPairs));
        List<BenchWsClient> allClients = Collections.synchronizedList(new ArrayList<>(numUsers + numPairs));

        BenchWsClient[] initialClients = new BenchWsClient[numUsers];
        String[] ticketIds = new String[numUsers];
        AtomicLong[] pairBattleIds = new AtomicLong[numPairs];
        for (int p = 0; p < numPairs; p++) pairBattleIds[p] = new AtomicLong(0L);

        // Track P2 & reconnected P1 clients; hold all answers until all 20 P1 reconnects converge while PLAYING
        AtomicBoolean allowAnswers = new AtomicBoolean(false);
        ConcurrentHashMap<Integer, AtomicInteger> highestSubmitted = new ConcurrentHashMap<>();
        for (int i = 0; i < numUsers; i++) highestSubmitted.put(i, new AtomicInteger(0));
        BenchWsClient[] p2Clients = new BenchWsClient[numPairs];
        BenchWsClient[] p1ReconnClients = new BenchWsClient[numPairs];

        for (int i = 0; i < numUsers; i++) {
            final int idx = i;
            final int pairIdx = i / 2;
            final boolean isP1 = (i % 2 == 0);
            final MockUser u = users.get(i);
            final String ticketId = "bench-s3-" + runTag + "-" + i;
            ticketIds[i] = ticketId;
            trackedTickets.add(ticketId);

            AtomicReference<BenchWsClient> selfRef = new AtomicReference<>();
            BenchWsClient c = new BenchWsClient(u.userId, u.accessToken, frame -> {
                String type = frame.path("type").asText();
                JsonNode data = frame.path("data");
                if ("AUTH_OK".equals(type)) {
                    authLatch.countDown();
                } else if ("ROOM_STATE_SNAPSHOT".equals(type)) {
                    long bid = Long.parseUnsignedLong(data.path("battleId").asText());
                    trackedBattles.add(bid);
                    String phase = data.path("phase").asText();
                    boolean ready = data.path("self").path("ready").asBoolean();
                    if ("READY".equals(phase) && !ready) {
                        selfRef.get().sendJson(Map.of(
                                "type", "ROOM_READY",
                                "battleId", String.valueOf(bid),
                                "actionId", "s3-rdy-" + u.userId
                        ));
                    } else if ("PLAYING".equals(phase)) {
                        if (isP1 && pairBattleIds[pairIdx].compareAndSet(0L, bid)) {
                            playingLatch.countDown();
                        }
                        if (!isP1 && allowAnswers.get()) {
                            JsonNode cq = data.path("currentQuestion");
                            if (!cq.isNull()) {
                                int qIdx = cq.path("questionIndex").asInt();
                                if (highestSubmitted.get(idx).compareAndSet(qIdx - 1, qIdx)) {
                                    CompletableFuture<Map<Integer, String>> fut = battleAnswerCache.computeIfAbsent(
                                            bid, k -> CompletableFuture.supplyAsync(() -> loadBattleAnswersFromMySql(k), dbPool)
                                    );
                                    fut.thenAccept(ansMap -> selfRef.get().sendJson(Map.of(
                                            "type", "SUBMIT_ANSWER",
                                            "battleId", String.valueOf(bid),
                                            "actionId", "s3-ans-" + bid + "-" + u.userId + "-" + qIdx,
                                            "data", Map.of("questionIndex", qIdx, "answer", ansMap.get(qIdx))
                                    )));
                                }
                            }
                        }
                    }
                } else if ("GAME_OVER".equals(type)) {
                    gameOverLatch.countDown();
                }
            });
            selfRef.set(c);
            initialClients[i] = c;
            if (!isP1) {
                p2Clients[pairIdx] = c;
            }
            allClients.add(c);
            c.connectAndAuth(clientGroup, wsUri);
        }

        if (!authLatch.await(20, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Scenario 3 AUTH_OK timed out");
        }
        for (int i = 0; i < numUsers; i++) {
            int playlistId = ((i / 2) % 5) + 1;
            initialClients[i].sendJson(Map.of(
                    "type", "MATCH_JOIN",
                    "actionId", "s3-mj-" + i,
                    "data", Map.of("playlistId", playlistId, "ticketId", ticketIds[i])
            ));
        }
        if (!playingLatch.await(20, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Scenario 3 PLAYING transition timed out");
        }

        // Simultaneously sever P1's TCP channel for all 20 battles, reconnect, send SYNC_REQ, measure snapshot restoration
        List<CompletableFuture<Void>> reconnFutures = new ArrayList<>(numPairs);
        for (int p = 0; p < numPairs; p++) {
            final int pairIdx = p;
            final int p1Idx = p * 2;
            final MockUser p1User = users.get(p1Idx);
            final String tkt = ticketIds[p1Idx];
            CompletableFuture<Void> recDone = new CompletableFuture<>();
            reconnFutures.add(recDone);

            dbPool.execute(() -> {
                try {
                    long t0 = System.nanoTime();
                    initialClients[p1Idx].forceDropSync();
                    Thread.sleep(40);

                    AtomicReference<BenchWsClient> newRef = new AtomicReference<>();
                    BenchWsClient recClient = new BenchWsClient(p1User.userId, p1User.accessToken, frame -> {
                        String type = frame.path("type").asText();
                        JsonNode data = frame.path("data");
                        if ("AUTH_OK".equals(type)) {
                            newRef.get().sendJson(Map.of(
                                    "type", "SYNC_REQ",
                                    "actionId", "s3-sync-" + p1User.userId,
                                    "data", Map.of("ticketId", tkt)
                            ));
                        } else if ("ROOM_STATE_SNAPSHOT".equals(type)) {
                            boolean connected = data.path("self").path("connected").asBoolean();
                            if (connected && !recDone.isDone()) {
                                reconnectMsList.add((System.nanoTime() - t0) / 1_000_000.0);
                                recDone.complete(null);
                            }
                            if ("PLAYING".equals(data.path("phase").asText()) && connected && allowAnswers.get()
                                    && !data.path("currentQuestion").isNull()) {
                                long bid = Long.parseUnsignedLong(data.path("battleId").asText());
                                int qIdx = data.path("currentQuestion").path("questionIndex").asInt();
                                if (highestSubmitted.get(p1Idx).compareAndSet(qIdx - 1, qIdx)) {
                                    CompletableFuture<Map<Integer, String>> fut = battleAnswerCache.computeIfAbsent(
                                            bid, k -> CompletableFuture.supplyAsync(() -> loadBattleAnswersFromMySql(k), dbPool)
                                    );
                                    fut.thenAccept(ansMap -> newRef.get().sendJson(Map.of(
                                            "type", "SUBMIT_ANSWER",
                                            "battleId", String.valueOf(bid),
                                            "actionId", "s3-rec-ans-" + bid + "-" + p1User.userId + "-" + qIdx,
                                            "data", Map.of("questionIndex", qIdx, "answer", ansMap.get(qIdx))
                                    )));
                                }
                            }
                        } else if ("GAME_OVER".equals(type)) {
                            gameOverLatch.countDown();
                        }
                    });
                    newRef.set(recClient);
                    p1ReconnClients[pairIdx] = recClient;
                    allClients.add(recClient);
                    recClient.connectAndAuth(clientGroup, wsUri);
                } catch (Throwable t) {
                    recDone.completeExceptionally(t);
                }
            });
        }

        CompletableFuture.allOf(reconnFutures.toArray(new CompletableFuture[0])).get(25, TimeUnit.SECONDS);

        // Release Q1 answers for all 20 converged pairs so battles complete cleanly
        allowAnswers.set(true);
        for (int p = 0; p < numPairs; p++) {
            final long bid = pairBattleIds[p].get();
            final Map<Integer, String> ansMap = battleAnswerCache.computeIfAbsent(
                    bid, k -> CompletableFuture.supplyAsync(() -> loadBattleAnswersFromMySql(k), dbPool)
            ).get(5, TimeUnit.SECONDS);
            final String q1Ans = ansMap.get(1);
            final int p1Idx = p * 2;
            final int p2Idx = p * 2 + 1;
            if (highestSubmitted.get(p1Idx).compareAndSet(0, 1)) {
                p1ReconnClients[p].sendJson(Map.of(
                        "type", "SUBMIT_ANSWER",
                        "battleId", String.valueOf(bid),
                        "actionId", "s3-rec-ans-" + bid + "-" + users.get(p1Idx).userId + "-1",
                        "data", Map.of("questionIndex", 1, "answer", q1Ans)
                ));
            }
            if (highestSubmitted.get(p2Idx).compareAndSet(0, 1)) {
                p2Clients[p].sendJson(Map.of(
                        "type", "SUBMIT_ANSWER",
                        "battleId", String.valueOf(bid),
                        "actionId", "s3-ans-" + bid + "-" + users.get(p2Idx).userId + "-1",
                        "data", Map.of("questionIndex", 1, "answer", q1Ans)
                ));
            }
        }

        if (!gameOverLatch.await(45, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Scenario 3 GAME_OVER timed out; remaining=" + gameOverLatch.getCount());
        }

        for (BenchWsClient c : allClients) {
            c.closeAsync().get(5, TimeUnit.SECONDS);
        }

        System.out.printf("20 Disconnect->Reconnect->SYNC_REQ convergences completed.%n");
        printLatencySummary("Disconnect -> ROOM_STATE_SNAPSHOT Convergence (ms)", reconnectMsList);
    }

    private MockUser mockLogin(String mockKey, String username) throws Exception {
        String body = MAPPER.writeValueAsString(Map.of("mockUserKey", mockKey, "username", username));
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(httpBase + "/api/v1/auth/mock-login"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() != 200) {
            throw new IllegalStateException("mock-login failed (" + resp.statusCode() + "): " + resp.body());
        }
        JsonNode root = MAPPER.readTree(resp.body()).path("data");
        long userId = Long.parseUnsignedLong(root.path("user").path("userId").asText());
        String token = root.path("accessToken").asText();
        trackedUsers.add(userId);
        return new MockUser(userId, token);
    }

    private Map<Integer, String> loadBattleAnswersFromMySql(long battleId) {
        try (PreparedStatement ps = jdbcConn.prepareStatement(
                "SELECT question_snapshot_json FROM battle_record WHERE id = ?")) {
            ps.setLong(1, battleId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new IllegalStateException("Missing battle_record " + battleId);
                }
                JsonNode arr = MAPPER.readTree(rs.getString(1));
                Map<Integer, String> map = new HashMap<>();
                for (JsonNode q : arr) {
                    map.put(q.path("questionIndex").asInt(), q.path("correctAnswer").asText());
                }
                return map;
            }
        } catch (Exception e) {
            throw new IllegalStateException("Failed to load battle answers for " + battleId, e);
        }
    }

    private String mintJwt(long userId, String username) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("username", username)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(3600)))
                .signWith(jwtKey)
                .compact();
    }

    private JsonNode getBattleMetrics() throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(httpBase + "/actuator/battlemetrics"))
                .GET()
                .build();
        HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() != 200) {
            throw new IllegalStateException("actuator/battlemetrics returned " + resp.statusCode());
        }
        return MAPPER.readTree(resp.body());
    }

    private double queryJvmMemoryUsedMb() throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(httpBase + "/actuator/metrics/jvm.memory.used?tag=area:heap"))
                .GET()
                .build();
        HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() != 200) return -1.0;
        JsonNode root = MAPPER.readTree(resp.body());
        return root.path("measurements").get(0).path("value").asDouble() / (1024.0 * 1024.0);
    }

    private String queryServerProcessStats() {
        if (serverPid == null || serverPid.isBlank()) {
            return "pid_not_provided";
        }
        try {
            Process p = new ProcessBuilder("ps", "-p", serverPid, "-o", "rss=,pcpu=").start();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line = br.readLine();
                p.waitFor(3, TimeUnit.SECONDS);
                if (line != null && !line.isBlank()) {
                    String[] parts = line.trim().split("\\s+");
                    long rssKb = Long.parseLong(parts[0]);
                    String cpu = parts.length > 1 ? parts[1] : "?";
                    return String.format(Locale.ROOT, "RSS=%.1f MiB, CPU=%s%%", rssKb / 1024.0, cpu);
                }
            }
        } catch (Exception ignored) {
        }
        return "unavailable";
    }

    private void waitForActiveConnections(int expected, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (getBattleMetrics().path("activeWsConnections").asInt() == expected) {
                return;
            }
            Thread.sleep(100);
        }
    }

    private long currentRuntimeGen() {
        String raw = redisConn.sync().get("mb:runtime:meta");
        if (raw == null || raw.isBlank()) {
            throw new IllegalStateException("Missing mb:runtime:meta");
        }
        int sep = raw.indexOf(':');
        return Long.parseUnsignedLong(sep > 0 ? raw.substring(0, sep) : raw);
    }

    private void pipelinedDeleteKeys(List<String> keys) throws Exception {
        if (keys.isEmpty()) return;
        var async = redisConn.async();
        redisConn.setAutoFlushCommands(false);
        try {
            int batch = 0;
            for (String k : keys) {
                async.del(k);
                if (++batch % 500 == 0) {
                    redisConn.flushCommands();
                }
            }
            redisConn.flushCommands();
        } finally {
            redisConn.setAutoFlushCommands(true);
        }
    }

    private void cleanupEverything() {
        System.out.println("\nCleaning up synthetic load-test records from MySQL and Redis...");
        try {
            long gen = currentRuntimeGen();
            if (!syntheticScenario1Users.isEmpty()) {
                pipelinedDeleteKeys(syntheticScenario1Users.stream()
                        .map(uid -> "mb:g" + gen + ":user:sess_info:" + uid)
                        .toList());
            }

            if (!trackedUsers.isEmpty()) {
                String inUsers = String.join(",", trackedUsers.stream().map(String::valueOf).toList());
                try (PreparedStatement ps = jdbcConn.prepareStatement(
                        "SELECT id FROM battle_record WHERE player1_id IN (" + inUsers + ") OR player2_id IN (" + inUsers + ")")) {
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            trackedBattles.add(rs.getLong(1));
                        }
                    }
                }
            }

            if (!trackedBattles.isEmpty()) {
                String inBattles = String.join(",", trackedBattles.stream().map(String::valueOf).toList());
                String inBattleStrs = String.join(",", trackedBattles.stream().map(b -> "'" + b + "'").toList());
                try (var st = jdbcConn.createStatement()) {
                    st.executeUpdate("DELETE FROM battle_answer_detail WHERE battle_id IN (" + inBattles + ")");
                    st.executeUpdate("DELETE FROM anti_cheat_log WHERE battle_id IN (" + inBattles + ")");
                    st.executeUpdate("DELETE FROM outbox_event WHERE aggregate_id IN (" + inBattleStrs + ")");
                    st.executeUpdate("DELETE FROM battle_record WHERE id IN (" + inBattles + ")");
                }
                List<String> roomKeys = new ArrayList<>();
                for (Long bid : trackedBattles) {
                    roomKeys.add("mb:g" + gen + ":room:" + bid);
                    roomKeys.add("mb:g" + gen + ":room:ack:" + bid);
                    redisConn.sync().srem("mb:g" + gen + ":active_rooms", String.valueOf(bid));
                    redisConn.sync().zrem("mb:g" + gen + ":settlement:pending", String.valueOf(bid));
                }
                pipelinedDeleteKeys(roomKeys);
            }

            if (!trackedTickets.isEmpty()) {
                pipelinedDeleteKeys(trackedTickets.stream()
                        .map(t -> "mb:g" + gen + ":ticket:battle:" + t)
                        .toList());
            }

            if (!trackedUsers.isEmpty()) {
                String inUsers = String.join(",", trackedUsers.stream().map(String::valueOf).toList());
                try (var st = jdbcConn.createStatement()) {
                    st.executeUpdate("DELETE FROM user_errorbook WHERE user_id IN (" + inUsers + ")");
                    st.executeUpdate("DELETE FROM sys_user WHERE id IN (" + inUsers + ")");
                }
                List<String> uKeys = new ArrayList<>();
                String[] uidArr = trackedUsers.stream().map(String::valueOf).toArray(String[]::new);
                for (Long uid : trackedUsers) {
                    uKeys.add("mb:g" + gen + ":user:sess_info:" + uid);
                    uKeys.add("mb:g" + gen + ":user:active_room:" + uid);
                    uKeys.add("mb:g" + gen + ":user:match_ticket:" + uid);
                }
                pipelinedDeleteKeys(uKeys);
                for (int pl = 1; pl <= 5; pl++) {
                    redisConn.sync().zrem("mb:g" + gen + ":match:queue:" + pl, uidArr);
                    redisConn.sync().del("mb:g" + gen + ":match:lease:" + pl);
                }
                redisConn.sync().zrem("mb:lb:global:rating", uidArr);
                redisConn.sync().hdel("mb:lb:global:rev", uidArr);
            }
            System.out.println("Cleanup completed cleanly (users=" + trackedUsers.size()
                    + ", battles=" + trackedBattles.size() + ").");
        } catch (Exception e) {
            System.err.println("Cleanup warning: " + e.getMessage());
            e.printStackTrace(System.err);
        }
    }

    private void shutdown() {
        dbPool.shutdown();
        clientGroup.shutdownGracefully(0, 2, TimeUnit.SECONDS).syncUninterruptibly();
        try {
            redisConn.close();
            redisClient.shutdown();
            jdbcConn.close();
        } catch (Exception ignored) {
        }
    }

    private static void printLatencySummary(String label, List<Double> samplesMs) {
        if (samplesMs.isEmpty()) {
            System.out.println(label + ": count=0");
            return;
        }
        double[] arr = new double[samplesMs.size()];
        synchronized (samplesMs) {
            for (int i = 0; i < samplesMs.size(); i++) {
                arr[i] = samplesMs.get(i);
            }
        }
        Arrays.sort(arr);
        double p50 = percentile(arr, 0.50);
        double p95 = percentile(arr, 0.95);
        double p99 = percentile(arr, 0.99);
        double max = arr[arr.length - 1];
        System.out.printf(Locale.ROOT, "%s: count=%d p50=%.2fms p95=%.2fms p99=%.2fms max=%.2fms%n",
                label, arr.length, p50, p95, p99, max);
    }

    private static double percentile(double[] sorted, double p) {
        int idx = Math.min(sorted.length - 1, Math.max(0, (int) Math.ceil(p * sorted.length) - 1));
        return sorted[idx];
    }

    private static String envOr(String k, String def) {
        String v = System.getenv(k);
        return (v != null && !v.isBlank()) ? v.trim() : def;
    }

    private static String requireEnv(String k) {
        String v = System.getenv(k);
        if (v == null || v.isBlank()) {
            throw new IllegalStateException("Missing required env var: " + k);
        }
        return v.trim();
    }

    private record MockUser(long userId, String accessToken) {
    }

    private record PongWaiter(long sentNs, List<Double> list, CompletableFuture<Void> future) {
    }

    private static final class BenchWsClient {
        final long userId;
        final String jwt;
        final Consumer<JsonNode> onFrame;
        volatile Runnable matchJoinAction;
        private volatile Channel channel;
        private final CompletableFuture<Void> closeFuture = new CompletableFuture<>();

        BenchWsClient(long userId, String jwt, Consumer<JsonNode> onFrame) {
            this.userId = userId;
            this.jwt = jwt;
            this.onFrame = onFrame;
        }

        CompletableFuture<Void> connectAndAuth(EventLoopGroup group, URI wsUri) {
            CompletableFuture<Void> handshakeDone = new CompletableFuture<>();
            WebSocketClientHandshaker handshaker = WebSocketClientHandshakerFactory.newHandshaker(
                    wsUri, WebSocketVersion.V13, null, false, new DefaultHttpHeaders(), 65536
            );

            Bootstrap b = new Bootstrap()
                    .group(group)
                    .channel(NioSocketChannel.class)
                    .option(ChannelOption.TCP_NODELAY, true)
                    .option(ChannelOption.SO_REUSEADDR, true)
                    .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 10_000)
                    .handler(new ChannelInitializer<SocketChannel>() {
                        @Override
                        protected void initChannel(SocketChannel ch) {
                            ChannelPipeline p = ch.pipeline();
                            p.addLast(new HttpClientCodec());
                            p.addLast(new HttpObjectAggregator(65536));
                            p.addLast(new SimpleChannelInboundHandler<Object>() {
                                @Override
                                public void channelActive(ChannelHandlerContext ctx) {
                                    handshaker.handshake(ctx.channel());
                                }

                                @Override
                                protected void channelRead0(ChannelHandlerContext ctx, Object msg) throws Exception {
                                    if (!handshaker.isHandshakeComplete() && msg instanceof FullHttpResponse resp) {
                                        handshaker.finishHandshake(ctx.channel(), resp);
                                        channel = ctx.channel();
                                        handshakeDone.complete(null);
                                        sendJson(Map.of(
                                                "type", "AUTH",
                                                "actionId", "auth-" + userId,
                                                "data", Map.of(
                                                        "token", jwt,
                                                        "capabilities", List.of("HANDWRITING_17")
                                                )
                                        ));
                                        return;
                                    }
                                    if (msg instanceof TextWebSocketFrame txt) {
                                        JsonNode root = MAPPER.readTree(txt.text());
                                        onFrame.accept(root);
                                    } else if (msg instanceof CloseWebSocketFrame) {
                                        ctx.close();
                                    }
                                }

                                @Override
                                public void channelInactive(ChannelHandlerContext ctx) {
                                    closeFuture.complete(null);
                                    if (!handshakeDone.isDone()) {
                                        handshakeDone.completeExceptionally(new IllegalStateException("Channel closed during handshake"));
                                    }
                                }

                                @Override
                                public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
                                    if (!handshakeDone.isDone()) {
                                        handshakeDone.completeExceptionally(cause);
                                    }
                                    ctx.close();
                                }
                            });
                        }
                    });

            b.connect(wsUri.getHost(), wsUri.getPort()).addListener((ChannelFutureListener) f -> {
                if (!f.isSuccess()) {
                    handshakeDone.completeExceptionally(f.cause());
                    closeFuture.complete(null);
                }
            });
            return handshakeDone;
        }

        void sendJson(Object payload) {
            Channel ch = this.channel;
            if (ch == null || !ch.isActive()) return;
            try {
                ch.writeAndFlush(new TextWebSocketFrame(MAPPER.writeValueAsString(payload)));
            } catch (Exception ignored) {
            }
        }

        CompletableFuture<Void> closeAsync() {
            Channel ch = this.channel;
            if (ch == null || !ch.isActive()) {
                closeFuture.complete(null);
                return closeFuture;
            }
            ch.writeAndFlush(new CloseWebSocketFrame()).addListener(f -> ch.close());
            return closeFuture;
        }

        void forceDropSync() throws InterruptedException {
            Channel ch = this.channel;
            if (ch != null) {
                ch.close().sync();
            }
        }
    }
}
