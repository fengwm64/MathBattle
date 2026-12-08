package com.mathbattle.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mathbattle.app.ws.WsGatewayLifecycle;
import com.mathbattle.domain.port.RuntimeMetaPort;
import com.mathbattle.infra.battle.RedisBattleRoomAdapter;
import com.mathbattle.infra.battle.RedisKeys;
import com.mathbattle.infra.battle.RedisPubSubDeliveryAdapter.RoutedFrame;
import com.mathbattle.infra.battle.RedisSessionRegistryAdapter;
import com.mathbattle.infra.config.MathBattleProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;

import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "mathbattle.ws.enabled=true",
                "mathbattle.ws.port=0",
                "mathbattle.ws.max-frames-per-sec=20",
                "mathbattle.workers.enabled=true"
        }
)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@EnabledIfEnvironmentVariable(named = "RUN_LIVE_TESTS", matches = "true")
class WsGatewayEndToEndLiveTest {

    @LocalServerPort private int httpPort;
    @Autowired private WsGatewayLifecycle wsGateway;
    @Autowired private RuntimeMetaPort runtimeMeta;
    @Autowired private RedisSessionRegistryAdapter sessionRegistry;
    @Autowired private RedisBattleRoomAdapter roomAdapter;
    @Autowired private MathBattleProperties props;
    @Autowired private StringRedisTemplate redis;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ObjectMapper objectMapper;

    private final List<Long> createdUsers = new ArrayList<>();
    private final List<Long> createdBattles = new ArrayList<>();
    private final Set<String> createdTickets = new HashSet<>();
    private final List<WsClientSession> openedClients = new ArrayList<>();

    private final HttpClient httpClient = HttpClient.newBuilder()
            .proxy(ProxySelector.of(null))
            .build();

    @AfterEach
    void cleanup() {
        for (WsClientSession c : openedClients) {
            c.closeQuietly();
        }
        openedClients.clear();

        long gen = runtimeMeta.current().runtimeGeneration();
        for (Long bid : createdBattles) {
            jdbcTemplate.update("DELETE FROM battle_answer_detail WHERE battle_id = ?", bid);
            jdbcTemplate.update("DELETE FROM anti_cheat_log WHERE battle_id = ?", bid);
            jdbcTemplate.update("DELETE FROM outbox_event WHERE aggregate_id = ?", String.valueOf(bid));
            jdbcTemplate.update("DELETE FROM battle_record WHERE id = ?", bid);
            redis.delete(List.of(RedisKeys.roomHash(gen, bid), RedisKeys.roomAck(gen, bid)));
            redis.opsForSet().remove(RedisKeys.activeRoomSet(gen), String.valueOf(bid));
            redis.opsForZSet().remove(RedisKeys.settlementPending(gen), String.valueOf(bid));
            var timers = redis.opsForZSet().range(RedisKeys.timers(gen), 0, -1);
            if (timers != null) {
                for (String m : timers) {
                    if (m != null && m.startsWith(bid + ":")) {
                        redis.opsForZSet().remove(RedisKeys.timers(gen), m);
                    }
                }
            }
        }
        for (String tid : createdTickets) {
            redis.delete(RedisKeys.ticketBattle(gen, tid));
        }
        for (Long uid : createdUsers) {
            jdbcTemplate.update("DELETE FROM user_errorbook WHERE user_id = ?", uid);
            jdbcTemplate.update("DELETE FROM sys_user WHERE id = ?", uid);
            redis.delete(List.of(
                    RedisKeys.sessInfo(gen, uid),
                    RedisKeys.activeRoom(gen, uid),
                    RedisKeys.matchTicket(gen, uid)
            ));
            for (int pl = 1; pl <= 5; pl++) {
                redis.opsForZSet().remove(RedisKeys.matchQueue(gen, pl), String.valueOf(uid));
                redis.delete(RedisKeys.matchLease(gen, pl));
            }
            redis.opsForZSet().remove("mb:lb:global:rating", String.valueOf(uid));
            redis.opsForHash().delete("mb:lb:global:rev", String.valueOf(uid));
        }
        createdUsers.clear();
        createdBattles.clear();
        createdTickets.clear();
    }

    private record MockLoginResult(long userId, String accessToken) {
    }

    private MockLoginResult mockLogin(String tag) throws Exception {
        String key = "ws_e2e_" + tag + "_" + UUID.randomUUID();
        String body = objectMapper.writeValueAsString(Map.of("mockUserKey", key, "username", "Ws_" + tag));
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + httpPort + "/api/v1/auth/mock-login"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, resp.statusCode(), resp.body());
        JsonNode root = objectMapper.readTree(resp.body());
        long uid = Long.parseUnsignedLong(root.path("data").path("user").path("userId").asText());
        String tok = root.path("data").path("accessToken").asText();
        createdUsers.add(uid);
        return new MockLoginResult(uid, tok);
    }

    private JsonNode getBattleActive(String token, String ticketId) throws Exception {
        String url = "http://127.0.0.1:" + httpPort + "/api/v1/battle/active"
                + (ticketId != null ? "?ticketId=" + ticketId : "");
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Authorization", "Bearer " + token)
                .GET()
                .build();
        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, resp.statusCode(), resp.body());
        return objectMapper.readTree(resp.body()).path("data");
    }

    private WsClientSession connectWs() throws Exception {
        URI wsUri = URI.create("ws://127.0.0.1:" + wsGateway.getBoundPort() + "/ws");
        WsClientSession client = WsClientSession.connect(httpClient, wsUri, objectMapper);
        openedClients.add(client);
        return client;
    }

    @Test
    void twoClientsFullRankedPvpOverRealWebSocketAndRestActiveCheck() throws Exception {
        MockLoginResult u1 = mockLogin("P1");
        MockLoginResult u2 = mockLogin("P2");

        WsClientSession ws1 = connectWs();
        WsClientSession ws2 = connectWs();

        ws1.sendJson(Map.of(
                "type", "AUTH",
                "actionId", "auth-1",
                "data", Map.of("token", u1.accessToken(), "capabilities", List.of("HANDWRITING_17"))
        ));
        ws2.sendJson(Map.of(
                "type", "AUTH",
                "actionId", "auth-2",
                "data", Map.of("token", u2.accessToken(), "capabilities", List.of("HANDWRITING_17"))
        ));
        JsonNode authOk1 = ws1.awaitFrame(f -> "AUTH_OK".equals(f.path("type").asText()), 5_000);
        JsonNode authOk2 = ws2.awaitFrame(f -> "AUTH_OK".equals(f.path("type").asText()), 5_000);
        assertEquals(String.valueOf(u1.userId()), authOk1.path("data").path("userId").asText());
        assertEquals(String.valueOf(u2.userId()), authOk2.path("data").path("userId").asText());

        String t1 = "ws-tk1-" + UUID.randomUUID();
        String t2 = "ws-tk2-" + UUID.randomUUID();
        createdTickets.add(t1);
        createdTickets.add(t2);

        ws1.sendJson(Map.of("type", "MATCH_JOIN", "actionId", "mj-1", "data", Map.of("playlistId", 1, "ticketId", t1)));
        ws2.sendJson(Map.of("type", "MATCH_JOIN", "actionId", "mj-2", "data", Map.of("playlistId", 1, "ticketId", t2)));

        JsonNode mf1 = ws1.awaitFrame(f -> "MATCH_FOUND".equals(f.path("type").asText()), 8_000);
        JsonNode mf2 = ws2.awaitFrame(f -> "MATCH_FOUND".equals(f.path("type").asText()), 8_000);
        assertTrue(mf1.path("data").path("advisory").asBoolean());
        long battleId = Long.parseUnsignedLong(mf1.path("battleId").asText());
        assertEquals(battleId, Long.parseUnsignedLong(mf2.path("battleId").asText()));
        createdBattles.add(battleId);

        JsonNode readySnap1 = ws1.awaitFrame(
                f -> "ROOM_STATE_SNAPSHOT".equals(f.path("type").asText())
                        && "READY".equals(f.path("data").path("phase").asText()), 5_000);
        assertTrue(readySnap1.path("data").path("currentQuestion").isNull());

        JsonNode restActive = getBattleActive(u1.accessToken(), t1);
        assertEquals("ACTIVE_ROOM", restActive.path("state").asText());
        assertEquals(String.valueOf(battleId), restActive.path("battleId").asText());

        // Both READY -> COUNTDOWN -> real BattleTimerWorker transitions to PLAYING
        ws1.sendJson(Map.of("type", "ROOM_READY", "battleId", String.valueOf(battleId), "actionId", "r1"));
        ws2.sendJson(Map.of("type", "ROOM_READY", "battleId", String.valueOf(battleId), "actionId", "r2"));

        ws1.awaitFrame(f -> "ROOM_STATE_SNAPSHOT".equals(f.path("type").asText())
                && "COUNTDOWN".equals(f.path("data").path("phase").asText()), 5_000);

        JsonNode playingSnap1 = ws1.awaitFrame(
                f -> "ROOM_STATE_SNAPSHOT".equals(f.path("type").asText())
                        && "PLAYING".equals(f.path("data").path("phase").asText()), 8_000);
        ws2.awaitFrame(
                f -> "ROOM_STATE_SNAPSHOT".equals(f.path("type").asText())
                        && "PLAYING".equals(f.path("data").path("phase").asText()), 8_000);
        assertFalse(playingSnap1.path("data").path("currentQuestion").isNull());
        assertFalse(playingSnap1.toString().contains("correctAnswer"), "WS snapshot MUST NOT leak correctAnswer");

        // Heartbeat -> PONG with presenceExpiryMs > 0
        ws1.sendJson(Map.of("type", "HEARTBEAT", "battleId", String.valueOf(battleId), "actionId", "hb-1"));
        JsonNode pong = ws1.awaitFrame(f -> "PONG".equals(f.path("type").asText()), 5_000);
        assertTrue(pong.path("data").path("presenceExpiryMs").asLong() > 0L);

        // Read frozen questions from SQL and solve Q1..Q5 via real WS
        String qSnapJson = jdbcTemplate.queryForObject(
                "SELECT question_snapshot_json FROM battle_record WHERE id = ?", String.class, battleId);
        JsonNode qArr = objectMapper.readTree(qSnapJson);
        assertEquals(5, qArr.size());

        for (int i = 0; i < qArr.size(); i++) {
            JsonNode q = qArr.get(i);
            int qIdx = q.path("questionIndex").asInt();
            String ans = q.path("correctAnswer").asText();
            ws1.sendJson(Map.of(
                    "type", "SUBMIT_ANSWER",
                    "battleId", String.valueOf(battleId),
                    "actionId", "ans-" + qIdx,
                    "data", Map.of("questionIndex", qIdx, "answer", ans)
            ));
            JsonNode ack = ws1.awaitFrame(
                    f -> "ANSWER_ACK".equals(f.path("type").asText())
                            && f.path("data").path("questionIndex").asInt() == qIdx, 5_000);
            assertTrue(ack.path("data").path("accepted").asBoolean());
            assertTrue(ack.path("data").path("correct").asBoolean());
        }

        JsonNode go1 = ws1.awaitFrame(f -> "GAME_OVER".equals(f.path("type").asText()), 8_000);
        JsonNode go2 = ws2.awaitFrame(f -> "GAME_OVER".equals(f.path("type").asText()), 8_000);
        assertEquals("FINISHED", go1.path("data").path("status").asText());
        assertEquals(String.valueOf(u1.userId()), go1.path("data").path("winnerId").asText());
        assertEquals(go1.path("data").path("confirmedAtMs").asLong(), go2.path("data").path("confirmedAtMs").asLong());

        JsonNode restConfirmed = getBattleActive(u1.accessToken(), t1);
        assertEquals("CONFIRMED", restConfirmed.path("state").asText());
        assertNotNull(restConfirmed.path("outcome").path("confirmedAtMs").asText());
    }

    @Test
    void multiDeviceKickPubSubRoutingOversizedFrameAndReconnectSync() throws Exception {
        MockLoginResult user = mockLogin("MULTI");
        long gen = runtimeMeta.current().runtimeGeneration();
        String nodeId = props.nodeId() != null ? props.nodeId() : "node-1";

        WsClientSession wsA = connectWs();
        wsA.sendJson(Map.of(
                "type", "AUTH",
                "actionId", "a1",
                "data", Map.of("token", user.accessToken(), "capabilities", List.of("HANDWRITING_17"))
        ));
        JsonNode okA = wsA.awaitFrame(f -> "AUTH_OK".equals(f.path("type").asText()), 5_000);
        String sess1 = okA.path("data").path("sessionGen").asText();

        WsClientSession wsB = connectWs();
        wsB.sendJson(Map.of(
                "type", "AUTH",
                "actionId", "a2",
                "data", Map.of("token", user.accessToken(), "capabilities", List.of("HANDWRITING_17"))
        ));
        JsonNode okB = wsB.awaitFrame(f -> "AUTH_OK".equals(f.path("type").asText()), 5_000);
        String sess2 = okB.path("data").path("sessionGen").asText();
        assertNotEquals(sess1, sess2);

        // Old socket A receives KICKED and closes; sess_info still holds sess2
        wsA.awaitFrame(f -> "KICKED".equals(f.path("type").asText()), 5_000);
        assertTrue(wsA.awaitClosed(5_000), "Kicked old WS connection must close cleanly");
        Thread.sleep(200);
        var infoAfterKick = sessionRegistry.getSessionInfo(gen, user.userId()).orElseThrow();
        assertEquals(sess2, infoAfterKick.sessionGen());
        assertFalse(infoAfterKick.connId().isBlank());

        // Publish RoutedFrame via Redis Pub/Sub channel mb:ws:node:{nodeId} -> wsB receives it
        String customPong = objectMapper.writeValueAsString(Map.of(
                "type", "PONG",
                "runtimeGen", String.valueOf(gen),
                "timestamp", 987654321L,
                "data", Map.of("serverTimeMs", 987654321L)
        ));
        String routedJson = objectMapper.writeValueAsString(
                new RoutedFrame(nodeId, infoAfterKick.connId(), user.userId(), customPong));
        redis.convertAndSend(RedisKeys.wsNodeChannel(nodeId), routedJson);
        JsonNode pubSubRecv = wsB.awaitFrame(
                f -> "PONG".equals(f.path("type").asText())
                        && f.path("data").path("serverTimeMs").asLong() == 987654321L, 5_000);
        assertEquals(987654321L, pubSubRecv.path("data").path("serverTimeMs").asLong());

        // Oversized (> 8KB) frame triggers error & closure without affecting wsB
        WsClientSession wsBad = connectWs();
        wsBad.sendRawText("{\"type\":\"AUTH\",\"data\":\"" + "x".repeat(9000) + "\"}");
        assertTrue(wsBad.awaitClosed(5_000), "Oversized >8KB frame must be closed");

        // Real 8s bot fallback in playlist 2, then disconnect wsB and reconnect via wsC SYNC_REQ
        String tkBot = "ws-bot-" + UUID.randomUUID();
        createdTickets.add(tkBot);
        wsB.sendJson(Map.of("type", "MATCH_JOIN", "actionId", "mj-b", "data", Map.of("playlistId", 2, "ticketId", tkBot)));
        JsonNode mfBot = wsB.awaitFrame(f -> "MATCH_FOUND".equals(f.path("type").asText()), 13_000);
        assertEquals("BOT_PRACTICE", mfBot.path("data").path("battleType").asText());
        long battleId = Long.parseUnsignedLong(mfBot.path("battleId").asText());
        createdBattles.add(battleId);
        wsB.awaitFrame(f -> "ROOM_STATE_SNAPSHOT".equals(f.path("type").asText()), 5_000);

        // Close wsB and wait until Redis room reflects disconnected state
        wsB.closeQuietly();
        long waitDisc = System.currentTimeMillis() + 5_000L;
        while (System.currentTimeMillis() < waitDisc) {
            var lr = roomAdapter.loadRoom(gen, battleId);
            if (lr.isPresent() && !lr.get().snapshot().p1().connected()) {
                break;
            }
            Thread.sleep(50);
        }
        assertFalse(roomAdapter.loadRoom(gen, battleId).orElseThrow().snapshot().p1().connected());

        // Reconnect wsC, AUTH + SYNC_REQ -> rebinds room sessionGen & restores self.connected=true
        WsClientSession wsC = connectWs();
        wsC.sendJson(Map.of(
                "type", "AUTH",
                "actionId", "ac",
                "data", Map.of("token", user.accessToken(), "capabilities", List.of("HANDWRITING_17"))
        ));
        JsonNode okC = wsC.awaitFrame(f -> "AUTH_OK".equals(f.path("type").asText()), 5_000);
        String sess3 = okC.path("data").path("sessionGen").asText();

        wsC.sendJson(Map.of("type", "SYNC_REQ", "actionId", "sync-1", "data", Map.of("ticketId", tkBot)));
        JsonNode rebindSnap = wsC.awaitFrame(f -> "ROOM_STATE_SNAPSHOT".equals(f.path("type").asText()), 5_000);
        assertTrue(rebindSnap.path("data").path("self").path("connected").asBoolean());
        assertEquals(sess3, roomAdapter.loadRoom(gen, battleId).orElseThrow().p1BoundSess());
    }

    private static final class WsClientSession {
        private final WebSocket webSocket;
        private final ObjectMapper objectMapper;
        private final BlockingQueue<JsonNode> frames = new LinkedBlockingQueue<>();
        private final CountDownLatch closeLatch = new CountDownLatch(1);
        private final StringBuilder fragmentBuffer = new StringBuilder();

        private WsClientSession(HttpClient client, URI uri, ObjectMapper objectMapper) throws Exception {
            this.objectMapper = objectMapper;
            this.webSocket = client.newWebSocketBuilder()
                    .buildAsync(uri, new WebSocket.Listener() {
                        @Override
                        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
                            synchronized (fragmentBuffer) {
                                fragmentBuffer.append(data);
                                if (last) {
                                    String full = fragmentBuffer.toString();
                                    fragmentBuffer.setLength(0);
                                    try {
                                        frames.offer(objectMapper.readTree(full));
                                    } catch (Exception ignored) {
                                    }
                                }
                            }
                            return WebSocket.Listener.super.onText(ws, data, last);
                        }

                        @Override
                        public CompletionStage<?> onClose(WebSocket ws, int statusCode, String reason) {
                            closeLatch.countDown();
                            return null;
                        }

                        @Override
                        public void onError(WebSocket ws, Throwable error) {
                            closeLatch.countDown();
                        }
                    })
                    .get(5, TimeUnit.SECONDS);
        }

        static WsClientSession connect(HttpClient client, URI uri, ObjectMapper mapper) throws Exception {
            return new WsClientSession(client, uri, mapper);
        }

        void sendJson(Object obj) throws Exception {
            webSocket.sendText(objectMapper.writeValueAsString(obj), true).get(5, TimeUnit.SECONDS);
        }

        void sendRawText(String raw) throws Exception {
            webSocket.sendText(raw, true).get(5, TimeUnit.SECONDS);
        }

        JsonNode awaitFrame(Predicate<JsonNode> matcher, long timeoutMs) throws InterruptedException {
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < deadline) {
                long rem = Math.max(10L, deadline - System.currentTimeMillis());
                JsonNode f = frames.poll(rem, TimeUnit.MILLISECONDS);
                if (f != null && matcher.test(f)) {
                    return f;
                }
            }
            fail("Timed out after " + timeoutMs + "ms waiting for matching WS frame");
            return null;
        }

        boolean awaitClosed(long timeoutMs) throws InterruptedException {
            return closeLatch.await(timeoutMs, TimeUnit.MILLISECONDS);
        }

        void closeQuietly() {
            try {
                webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "bye").get(1, TimeUnit.SECONDS);
            } catch (Exception ignored) {
                try {
                    webSocket.abort();
                } catch (Exception ignored2) {
                }
            }
        }
    }
}
