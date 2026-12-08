package com.mathbattle.infra.battle;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mathbattle.domain.port.RuntimeMetaPort.RuntimeIncarnation;
import com.mathbattle.domain.user.ClientCapability;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class RedisSessionRegistryAdapter {

    public record AuthBindResult(
            boolean ok,
            String errorReason,
            String sessionGen,
            String capabilityRev,
            String oldNodeId,
            String oldConnId
    ) {
    }

    public record SessionInfo(
            String nodeId,
            String connId,
            String sessionGen,
            String capabilityRev,
            Set<ClientCapability> capabilities
    ) {
    }

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    @SuppressWarnings("rawtypes")
    private final DefaultRedisScript<List> wsAuthBindScript;
    @SuppressWarnings("rawtypes")
    private final DefaultRedisScript<List> wsUnbindIfMatchScript;

    public RedisSessionRegistryAdapter(
            StringRedisTemplate redis,
            ObjectMapper objectMapper,
            @Qualifier("wsAuthBindScript") @SuppressWarnings("rawtypes") DefaultRedisScript<List> wsAuthBindScript,
            @Qualifier("wsUnbindIfMatchScript") @SuppressWarnings("rawtypes") DefaultRedisScript<List> wsUnbindIfMatchScript
    ) {
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.wsAuthBindScript = wsAuthBindScript;
        this.wsUnbindIfMatchScript = wsUnbindIfMatchScript;
    }

    @SuppressWarnings("unchecked")
    public AuthBindResult bindSession(
            RuntimeIncarnation inc,
            long userId,
            String nodeId,
            String connId,
            Set<ClientCapability> capabilities
    ) {
        try {
            List<String> sortedCaps = (capabilities == null || capabilities.isEmpty()
                    ? Set.of(ClientCapability.HANDWRITING_17) : capabilities)
                    .stream().map(Enum::name).sorted().toList();
            String capsJson = objectMapper.writeValueAsString(sortedCaps);
            long gen = inc.runtimeGeneration();
            List<Object> res = redis.execute(
                    wsAuthBindScript,
                    List.of(
                            RedisKeys.RUNTIME_META,
                            RedisKeys.sessSeq(gen),
                            RedisKeys.capSeq(gen),
                            RedisKeys.sessInfo(gen, userId),
                            RedisKeys.matchTicket(gen, userId)
                    ),
                    Long.toUnsignedString(gen),
                    inc.redisRunId(),
                    inc.redisReplId(),
                    nodeId,
                    connId,
                    capsJson
            );
            if (res == null || res.isEmpty()) {
                return new AuthBindResult(false, "EMPTY_REDIS_REPLY", null, null, "", "");
            }
            String status = String.valueOf(res.get(0));
            if (!"OK".equals(status)) {
                return new AuthBindResult(false, res.size() > 1 ? String.valueOf(res.get(1)) : status,
                        null, null, "", "");
            }
            return new AuthBindResult(
                    true,
                    null,
                    String.valueOf(res.get(1)),
                    String.valueOf(res.get(2)),
                    res.size() > 3 && res.get(3) != null ? String.valueOf(res.get(3)) : "",
                    res.size() > 4 && res.get(4) != null ? String.valueOf(res.get(4)) : ""
            );
        } catch (Exception e) {
            throw new IllegalStateException("wsAuthBind failed", e);
        }
    }

    @SuppressWarnings("unchecked")
    public boolean unbindIfMatch(RuntimeIncarnation inc, long userId, String expectedSessionGen) {
        long gen = inc.runtimeGeneration();
        List<Object> res = redis.execute(
                wsUnbindIfMatchScript,
                List.of(RedisKeys.RUNTIME_META, RedisKeys.sessInfo(gen, userId)),
                Long.toUnsignedString(gen),
                inc.redisRunId(),
                inc.redisReplId(),
                expectedSessionGen
        );
        return res != null && !res.isEmpty() && "OK".equals(String.valueOf(res.get(0)));
    }

    public Optional<SessionInfo> getSessionInfo(long gen, long userId) {
        Map<Object, Object> entries = redis.opsForHash().entries(RedisKeys.sessInfo(gen, userId));
        if (entries == null || entries.isEmpty()) {
            return Optional.empty();
        }
        String capsJson = stringVal(entries.get("capabilitiesJson"));
        Set<ClientCapability> caps = Set.of(ClientCapability.HANDWRITING_17);
        if (capsJson != null && !capsJson.isBlank()) {
            try {
                List<String> list = objectMapper.readValue(capsJson, new TypeReference<>() {});
                caps = list.stream().map(ClientCapability::valueOf).collect(Collectors.toUnmodifiableSet());
            } catch (Exception ignored) {
            }
        }
        return Optional.of(new SessionInfo(
                stringVal(entries.get("nodeId")),
                stringVal(entries.get("connId")),
                stringVal(entries.get("sessionGen")),
                stringVal(entries.get("capabilityRev")),
                caps
        ));
    }

    public Optional<String> getActiveRoomMarker(long gen, long userId) {
        return Optional.ofNullable(redis.opsForValue().get(RedisKeys.activeRoom(gen, userId)))
                .filter(s -> !s.isBlank());
    }

    public Optional<String> getMatchTicketRaw(long gen, long userId) {
        return Optional.ofNullable(redis.opsForValue().get(RedisKeys.matchTicket(gen, userId)))
                .filter(s -> !s.isBlank());
    }

    private static String stringVal(Object o) {
        return o == null ? "" : String.valueOf(o);
    }
}
