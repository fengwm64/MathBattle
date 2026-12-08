package com.mathbattle.app.ws;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mathbattle.domain.common.DomainException;
import com.mathbattle.domain.common.ErrorCode;
import com.mathbattle.domain.port.MessageDeliveryPort;
import com.mathbattle.domain.port.RuntimeMetaPort;
import com.mathbattle.domain.port.TokenServicePort;
import com.mathbattle.domain.user.ClientCapability;
import com.mathbattle.infra.battle.BattleActiveQueryService;
import com.mathbattle.infra.battle.BattleRoomCommandService;
import com.mathbattle.infra.battle.BattleSnapshotMapper;
import com.mathbattle.infra.battle.MatchmakingCoordinatorService;
import com.mathbattle.infra.battle.RedisBattleRoomAdapter;
import com.mathbattle.infra.battle.RedisSessionRegistryAdapter;
import com.mathbattle.infra.config.MathBattleProperties;
import com.mathbattle.protocol.rest.BattleActiveDtos;
import com.mathbattle.protocol.ws.WsMessages;
import com.mathbattle.protocol.ws.WsMessages.WsMessageType;
import com.mathbattle.ws.WsInboundDispatcher;
import com.mathbattle.ws.WsSessionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

@Component
public class WsInboundDispatcherImpl implements WsInboundDispatcher {
    private static final Logger log = LoggerFactory.getLogger(WsInboundDispatcherImpl.class);

    private final ObjectMapper objectMapper;
    private final TokenServicePort tokenService;
    private final RuntimeMetaPort runtimeMeta;
    private final RedisSessionRegistryAdapter sessionRegistry;
    private final RedisBattleRoomAdapter roomAdapter;
    private final MatchmakingCoordinatorService matchmaking;
    private final BattleRoomCommandService commandService;
    private final BattleActiveQueryService activeQueryService;
    private final BattleSnapshotMapper snapshotMapper;
    private final MessageDeliveryPort deliveryPort;
    private final MathBattleProperties props;

    public WsInboundDispatcherImpl(
            ObjectMapper objectMapper,
            TokenServicePort tokenService,
            RuntimeMetaPort runtimeMeta,
            RedisSessionRegistryAdapter sessionRegistry,
            RedisBattleRoomAdapter roomAdapter,
            MatchmakingCoordinatorService matchmaking,
            BattleRoomCommandService commandService,
            BattleActiveQueryService activeQueryService,
            BattleSnapshotMapper snapshotMapper,
            MessageDeliveryPort deliveryPort,
            MathBattleProperties props
    ) {
        this.objectMapper = objectMapper;
        this.tokenService = tokenService;
        this.runtimeMeta = runtimeMeta;
        this.sessionRegistry = sessionRegistry;
        this.roomAdapter = roomAdapter;
        this.matchmaking = matchmaking;
        this.commandService = commandService;
        this.activeQueryService = activeQueryService;
        this.snapshotMapper = snapshotMapper;
        this.deliveryPort = deliveryPort;
        this.props = props;
    }

    @Override
    public void onTextFrame(WsSessionContext ctx, String text) {
        String actionId = null;
        try {
            JsonNode root = objectMapper.readTree(text);
            String typeRaw = textOrNull(root.get("type"));
            actionId = textOrNull(root.get("actionId"));
            if (typeRaw == null) {
                sendError(ctx, ErrorCode.BAD_REQUEST.code(), "缺少消息类型 type", actionId);
                return;
            }
            WsMessageType type = WsMessageType.valueOf(typeRaw);
            Long battleId = parseLongNode(root.get("battleId"));
            JsonNode dataNode = root.get("data");

            if (type == WsMessageType.AUTH) {
                handleAuth(ctx, dataNode, actionId);
                return;
            }
            if (!ctx.isAuthenticated()) {
                sendError(ctx, ErrorCode.UNAUTHORIZED.code(), "未认证的 WebSocket 连接", actionId);
                return;
            }
            if (ctx.runtimeGen() != runtimeMeta.current().runtimeGeneration()) {
                ctx.sendAndClose(errorJson(ErrorCode.RECOVERING.code(), "RUNTIME_GENERATION_CHANGED", actionId));
                return;
            }

            switch (type) {
                case HEARTBEAT -> handleHeartbeat(ctx, battleId, actionId);
                case MATCH_JOIN -> {
                    WsMessages.MatchJoinPayload req = treeToValue(dataNode, WsMessages.MatchJoinPayload.class);
                    matchmaking.joinQueue(ctx.userId(), req.playlistId(), req.ticketId(), ctx.sessionGen());
                }
                case MATCH_CANCEL -> {
                    WsMessages.MatchCancelPayload req = dataNode != null && !dataNode.isNull()
                            ? treeToValue(dataNode, WsMessages.MatchCancelPayload.class)
                            : new WsMessages.MatchCancelPayload(null);
                    matchmaking.cancelQueue(ctx.userId(), ctx.sessionGen(), req.ticketId());
                }
                case ROOM_READY -> {
                    long bid = requireActiveBattleId(ctx.userId(), battleId);
                    commandService.processMarkReady(ctx.userId(), ctx.sessionGen(), bid);
                }
                case SUBMIT_ANSWER -> {
                    long bid = requireActiveBattleId(ctx.userId(), battleId);
                    WsMessages.SubmitAnswerPayload req = treeToValue(dataNode, WsMessages.SubmitAnswerPayload.class);
                    commandService.processSubmitAnswer(
                            ctx.userId(), ctx.sessionGen(), bid, actionId, req.questionIndex(), req.answer());
                }
                case SURRENDER -> {
                    long bid = requireActiveBattleId(ctx.userId(), battleId);
                    boolean surrendered = commandService.processSurrender(ctx.userId(), ctx.sessionGen(), bid);
                    if (!surrendered) {
                        sendError(ctx, ErrorCode.BAD_REQUEST.code(), "当前阶段暂不可投降，请等待进入对局", actionId);
                    }
                }
                case SYNC_REQ -> handleSyncReq(ctx, dataNode, actionId);
                default -> sendError(ctx, ErrorCode.BAD_REQUEST.code(), "不支持的上行指令: " + type, actionId);
            }
        } catch (DomainException ex) {
            String msg = ex.getMessage() != null ? ex.getMessage() : "";
            boolean incarnationErr = ex.errorCode() == ErrorCode.RECOVERING
                    && (msg.contains("INCARNATION_MISMATCH") || msg.contains("META_MISMATCH"));
            if (incarnationErr) {
                try {
                    runtimeMeta.resync();
                } catch (Exception resyncEx) {
                    log.warn("Failed to resync runtime incarnation after {}", msg, resyncEx);
                }
            }
            if (ctx.isAuthenticated() && (incarnationErr
                    || ex.errorCode() == ErrorCode.UNAUTHORIZED
                    || ctx.runtimeGen() != runtimeMeta.current().runtimeGeneration())) {
                ctx.sendAndClose(errorJson(ex.errorCode().code(), ex.getMessage(), actionId));
            } else {
                sendError(ctx, ex.errorCode().code(), ex.getMessage(), actionId);
            }
        } catch (IllegalArgumentException ex) {
            sendError(ctx, ErrorCode.BAD_REQUEST.code(), "无效消息格式: " + ex.getMessage(), actionId);
        } catch (Exception ex) {
            log.warn("WS frame processing error connId={}", ctx.connId(), ex);
            sendError(ctx, ErrorCode.INTERNAL_ERROR.code(), "服务端处理失败", actionId);
        }
    }

    @Override
    public void onDisconnect(WsSessionContext ctx) {
        if (!ctx.isAuthenticated()) {
            return;
        }
        try {
            var inc = runtimeMeta.current();
            if (ctx.runtimeGen() != inc.runtimeGeneration()) {
                return;
            }
            long gen = inc.runtimeGeneration();
            sessionRegistry.unbindIfMatch(inc, ctx.userId(), ctx.sessionGen());
            sessionRegistry.getActiveRoomMarker(gen, ctx.userId()).ifPresent(marker -> {
                long bid = parseBattleIdFromMarker(marker);
                if (bid > 0L) {
                    commandService.processDisconnect(ctx.userId(), ctx.sessionGen(), bid);
                }
            });
        } catch (Exception e) {
            log.debug("onDisconnect cleanup skipped for userId={}", ctx.userId(), e);
        }
    }

    @Override
    public String buildRateLimitErrorJson() {
        return snapshotMapper.serializeEnvelope(
                WsMessageType.ERROR, null, null, null, null, System.currentTimeMillis(),
                new WsMessages.ErrorPayload(ErrorCode.RATE_LIMITED.code(), ErrorCode.RATE_LIMITED.defaultMessage(), null)
        );
    }

    @Override
    public String buildFrameTooLargeErrorJson() {
        return snapshotMapper.serializeEnvelope(
                WsMessageType.ERROR, null, null, null, null, System.currentTimeMillis(),
                new WsMessages.ErrorPayload(ErrorCode.BAD_REQUEST.code(), "消息长度超出 8KB 上限", null)
        );
    }

    private void handleAuth(WsSessionContext ctx, JsonNode dataNode, String actionId) throws Exception {
        if (dataNode == null || dataNode.isNull()) {
            sendError(ctx, ErrorCode.UNAUTHORIZED.code(), "AUTH 载荷缺失", actionId);
            return;
        }
        WsMessages.AuthPayload req = treeToValue(dataNode, WsMessages.AuthPayload.class);
        var claimsOpt = tokenService.verifyAccessToken(req.token());
        if (claimsOpt.isEmpty()) {
            ctx.sendAndClose(errorJson(ErrorCode.UNAUTHORIZED.code(), "Token 无效或已过期", actionId));
            return;
        }

        long userId = claimsOpt.get().userId();
        Set<ClientCapability> caps = parseCaps(req.capabilities());
        var inc = runtimeMeta.current();
        if (inc.recoveryState() != RuntimeMetaPort.RecoveryState.OPEN) {
            sendError(ctx, ErrorCode.RECOVERING.code(), ErrorCode.RECOVERING.defaultMessage(), actionId);
            return;
        }
        String nodeId = props.nodeId() != null ? props.nodeId() : "node-1";
        var bind = sessionRegistry.bindSession(inc, userId, nodeId, ctx.connId(), caps);
        if (!bind.ok() && ("INCARNATION_MISMATCH".equals(bind.errorReason())
                || "META_MISMATCH".equals(bind.errorReason()))) {
            try {
                inc = runtimeMeta.resync();
                if (inc.recoveryState() == RuntimeMetaPort.RecoveryState.OPEN) {
                    bind = sessionRegistry.bindSession(inc, userId, nodeId, ctx.connId(), caps);
                }
            } catch (Exception e) {
                log.warn("Failed to resync runtime incarnation during WS AUTH bind", e);
            }
        }
        if (!bind.ok()) {
            ctx.sendAndClose(errorJson(ErrorCode.RECOVERING.code(), "会话绑定失败: " + bind.errorReason(), actionId));
            return;
        }

        if (!bind.oldNodeId().isBlank() && !bind.oldConnId().isBlank()) {
            String kickEnv = snapshotMapper.serializeEnvelope(
                    WsMessageType.KICKED, null, inc.runtimeGeneration(), null, null, System.currentTimeMillis(),
                    new WsMessages.KickedPayload("账号已在另一处连接登录")
            );
            deliveryPort.kickConnection(bind.oldNodeId(), bind.oldConnId(), kickEnv);
        }

        ctx.markAuthenticated(userId, bind.sessionGen(), bind.capabilityRev(), inc.runtimeGeneration(), caps);
        String authOk = snapshotMapper.serializeEnvelope(
                WsMessageType.AUTH_OK, null, inc.runtimeGeneration(), null, actionId, System.currentTimeMillis(),
                new WsMessages.AuthOkPayload(userId, bind.sessionGen(), bind.capabilityRev(), inc.runtimeGeneration())
        );
        ctx.sendText(authOk);
    }

    private void handleHeartbeat(WsSessionContext ctx, Long explicitBattleId, String actionId) {
        var inc = runtimeMeta.current();
        long gen = inc.runtimeGeneration();
        Long activeBid = explicitBattleId;
        if (activeBid == null) {
            activeBid = sessionRegistry.getActiveRoomMarker(gen, ctx.userId())
                    .map(WsInboundDispatcherImpl::parseBattleIdFromMarker)
                    .filter(id -> id > 0L)
                    .orElse(null);
        }
        if (activeBid != null) {
            var hb = commandService.processHeartbeat(ctx.userId(), ctx.sessionGen(), activeBid);
            if (!hb.ok() && "LEASE_EXPIRED".equals(hb.reason())) {
                sendError(ctx, ErrorCode.GONE.code(), "LEASE_EXPIRED", actionId);
            } else if (!hb.ok() && ("INCARNATION_MISMATCH".equals(hb.reason()) || "META_MISMATCH".equals(hb.reason()))) {
                throw new DomainException(ErrorCode.RECOVERING, hb.reason());
            } else if (!hb.ok() && "STALE_SESSION".equals(hb.reason())) {
                throw new DomainException(ErrorCode.UNAUTHORIZED, "WS 会话已过期");
            } else if (!hb.ok() && ("ROOM_NOT_ACTIVE".equals(hb.reason()) || "ROOM_NOT_FOUND".equals(hb.reason()))) {
                sendLobbyPong(ctx, inc, actionId);
            }
            return;
        }
        sendLobbyPong(ctx, inc, actionId);
    }

    private void sendLobbyPong(WsSessionContext ctx, RuntimeMetaPort.RuntimeIncarnation inc, String actionId) {
        var hb = roomAdapter.lobbyHeartbeat(inc, ctx.userId(), ctx.sessionGen());
        if (!hb.ok()) {
            if ("INCARNATION_MISMATCH".equals(hb.reason()) || "META_MISMATCH".equals(hb.reason())) {
                throw new DomainException(ErrorCode.RECOVERING, hb.reason());
            }
            if ("STALE_SESSION".equals(hb.reason())) {
                throw new DomainException(ErrorCode.UNAUTHORIZED, "WS 会话已过期");
            }
            throw new DomainException(ErrorCode.RECOVERING, hb.reason());
        }
        long nowMs = hb.serverTimeMs() > 0L ? hb.serverTimeMs() : System.currentTimeMillis();
        ctx.sendText(snapshotMapper.serializeEnvelope(
                WsMessageType.PONG, null, inc.runtimeGeneration(), null, actionId, nowMs,
                new WsMessages.PongPayload(nowMs, null)
        ));
    }

    private void handleSyncReq(WsSessionContext ctx, JsonNode dataNode, String actionId) throws Exception {
        String ticketId = null;
        if (dataNode != null && !dataNode.isNull()) {
            WsMessages.SyncReqPayload req = treeToValue(dataNode, WsMessages.SyncReqPayload.class);
            ticketId = req.ticketId();
        }
        BattleActiveDtos.ActiveBattleResponse resp = activeQueryService.queryActiveState(ctx.userId(), ticketId);
        switch (resp.state()) {
            case ACTIVE_ROOM -> {
                long gen = resp.runtimeGen();
                long bid = resp.battleId();
                var loadedOpt = roomAdapter.loadRoom(gen, bid);
                if (loadedOpt.isPresent()) {
                    var loaded = loadedOpt.get();
                    boolean isP1 = loaded.snapshot().p1().userId() == ctx.userId();
                    String boundSess = isP1 ? loaded.p1BoundSess() : loaded.p2BoundSess();
                    boolean connected = isP1 ? loaded.snapshot().p1().connected() : loaded.snapshot().p2().connected();
                    if (!Objects.equals(boundSess, ctx.sessionGen()) || !connected) {
                        commandService.processReconnect(ctx.userId(), ctx.sessionGen(), ctx.capabilities(), bid);
                        return;
                    }
                }
                if (resp.roomSnapshot() != null) {
                    ctx.sendText(snapshotMapper.serializeEnvelope(
                            WsMessageType.ROOM_STATE_SNAPSHOT,
                            resp.battleId(),
                            resp.runtimeGen(),
                            resp.roomSnapshot().roomVersion(),
                            actionId,
                            resp.roomSnapshot().serverTimeMs(),
                            resp.roomSnapshot()
                    ));
                }
            }
            case CONFIRMED -> {
                if (resp.outcome() != null) {
                    ctx.sendText(snapshotMapper.serializeEnvelope(
                            WsMessageType.GAME_OVER,
                            resp.battleId(),
                            resp.runtimeGen(),
                            "final",
                            actionId,
                            resp.outcome().confirmedAtMs() != null ? resp.outcome().confirmedAtMs() : System.currentTimeMillis(),
                            resp.outcome()
                    ));
                }
            }
            case SETTLING -> ctx.sendText(snapshotMapper.serializeEnvelope(
                    WsMessageType.ROOM_SETTLING, resp.battleId(), resp.runtimeGen(), null, actionId,
                    System.currentTimeMillis(),
                    new WsMessages.RoomSettlingPayload(resp.battleId(), resp.runtimeGen(), "SETTLING")
            ));
            case RECOVERING -> {
                var probe = roomAdapter.lobbyHeartbeat(runtimeMeta.current(), ctx.userId(), ctx.sessionGen());
                if (!probe.ok()) {
                    if ("INCARNATION_MISMATCH".equals(probe.reason()) || "META_MISMATCH".equals(probe.reason())) {
                        throw new DomainException(ErrorCode.RECOVERING, probe.reason());
                    }
                    if ("STALE_SESSION".equals(probe.reason())) {
                        throw new DomainException(ErrorCode.UNAUTHORIZED, "WS 会话已过期");
                    }
                }
                sendError(ctx, ErrorCode.RECOVERING.code(), "状态同步恢复中", actionId);
            }
            case MATCHING, NOT_FOUND -> {
                // No active battle to push; client uses REST/lobby state
            }
        }
    }

    private long requireActiveBattleId(long userId, Long explicitBattleId) {
        if (explicitBattleId != null && explicitBattleId > 0L) {
            return explicitBattleId;
        }
        long gen = runtimeMeta.current().runtimeGeneration();
        return sessionRegistry.getActiveRoomMarker(gen, userId)
                .map(WsInboundDispatcherImpl::parseBattleIdFromMarker)
                .filter(id -> id > 0L)
                .orElseThrow(() -> new DomainException(ErrorCode.NOT_FOUND, "未找到活跃对战房间"));
    }

    private <T> T treeToValue(JsonNode node, Class<T> clazz) throws Exception {
        if (node == null || node.isNull()) {
            throw new IllegalArgumentException("Missing data payload for " + clazz.getSimpleName());
        }
        return objectMapper.treeToValue(node, clazz);
    }

    private Set<ClientCapability> parseCaps(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return Set.of(ClientCapability.HANDWRITING_17);
        }
        Set<ClientCapability> caps = EnumSet.noneOf(ClientCapability.class);
        for (String item : raw) {
            if (item != null && !item.isBlank()) {
                caps.add(ClientCapability.valueOf(item.trim().toUpperCase()));
            }
        }
        return caps.isEmpty() ? Set.of(ClientCapability.HANDWRITING_17) : Set.copyOf(caps);
    }

    private void sendError(WsSessionContext ctx, int code, String msg, String actionId) {
        ctx.sendText(errorJson(code, msg, actionId));
    }

    private String errorJson(int code, String msg, String actionId) {
        return snapshotMapper.serializeEnvelope(
                WsMessageType.ERROR, null, null, null, actionId, System.currentTimeMillis(),
                new WsMessages.ErrorPayload(code, msg, actionId)
        );
    }

    private static String textOrNull(JsonNode node) {
        return (node != null && !node.isNull() && !node.asText().isBlank()) ? node.asText().trim() : null;
    }

    private static Long parseLongNode(JsonNode node) {
        if (node == null || node.isNull()) return null;
        if (node.isNumber()) return node.longValue();
        String s = node.asText().trim();
        if (s.isEmpty()) return null;
        return Long.parseUnsignedLong(s);
    }

    private static long parseBattleIdFromMarker(String marker) {
        if (marker == null || marker.isBlank()) return -1L;
        int sep = marker.indexOf(':');
        String idPart = sep > 0 ? marker.substring(0, sep) : marker;
        try {
            return Long.parseUnsignedLong(idPart);
        } catch (NumberFormatException e) {
            return -1L;
        }
    }
}
