package com.mathbattle.infra.redis;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mathbattle.domain.port.PracticeSessionPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

@Component
public class RedisPracticeSessionAdapter implements PracticeSessionPort {
    private static final String KEY_PREFIX = "mb:practice:";
    private static final Duration SESSION_TTL = Duration.ofMinutes(30);

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;

    public RedisPracticeSessionAdapter(StringRedisTemplate redis, ObjectMapper objectMapper) {
        this.redis = redis;
        this.objectMapper = objectMapper;
    }

    @Override
    public void save(PracticeSession session) {
        try {
            String json = objectMapper.writeValueAsString(session);
            redis.opsForValue().set(KEY_PREFIX + session.sessionId(), json, SESSION_TTL);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize practice session", e);
        }
    }

    @Override
    public Optional<PracticeSession> find(String sessionId, long userId) {
        String key = KEY_PREFIX + sessionId;
        String json = redis.opsForValue().get(key);
        if (json == null || json.isBlank()) {
            return Optional.empty();
        }
        try {
            PracticeSession session = objectMapper.readValue(json, PracticeSession.class);
            if (session.userId() != userId) {
                return Optional.empty();
            }
            return Optional.of(session);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to deserialize practice session", e);
        }
    }

    @Override
    public Optional<PracticeSession> findAndDelete(String sessionId, long userId) {
        String key = KEY_PREFIX + sessionId;
        String json = redis.opsForValue().get(key);
        if (json == null || json.isBlank()) {
            return Optional.empty();
        }
        try {
            PracticeSession session = objectMapper.readValue(json, PracticeSession.class);
            if (session.userId() != userId) {
                return Optional.empty();
            }
            String consumed = redis.opsForValue().getAndDelete(key);
            if (consumed == null) {
                return Optional.empty();
            }
            return Optional.of(objectMapper.readValue(consumed, PracticeSession.class));
        } catch (Exception e) {
            throw new IllegalStateException("Failed to deserialize practice session", e);
        }
    }
}
