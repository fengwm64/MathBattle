package com.mathbattle.infra.auth;

import com.mathbattle.domain.common.DomainException;
import com.mathbattle.domain.common.ErrorCode;
import com.mathbattle.domain.port.TokenServicePort;
import com.mathbattle.infra.config.MathBattleProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;

@Component
public class JwtTokenAdapter implements TokenServicePort {
    private static final String REFRESH_PREFIX = "mb:auth:refresh:";

    private final SecretKey secretKey;
    private final long accessTtlSec;
    private final long refreshTtlSec;
    private final StringRedisTemplate redis;

    public JwtTokenAdapter(MathBattleProperties props, StringRedisTemplate redis) {
        String secret = props.jwt().secret();
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException("JWT secret must be at least 32 bytes");
        }
        this.secretKey = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.accessTtlSec = props.jwt().accessTtlSec();
        this.refreshTtlSec = props.jwt().refreshTtlSec();
        this.redis = redis;
    }

    @Override
    public TokenPair issueTokenPair(long userId, String username) {
        Instant now = Instant.now();
        Instant exp = now.plusSeconds(accessTtlSec);

        String accessToken = Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("username", username)
                .issuedAt(Date.from(now))
                .expiration(Date.from(exp))
                .signWith(secretKey)
                .compact();

        String refreshToken = UUID.randomUUID().toString().replace("-", "")
                + UUID.randomUUID().toString().replace("-", "");
        redis.opsForValue().set(
                REFRESH_PREFIX + refreshToken,
                userId + "|" + username,
                Duration.ofSeconds(refreshTtlSec)
        );
        return new TokenPair(accessToken, refreshToken, accessTtlSec);
    }

    @Override
    public Optional<VerifiedClaims> verifyAccessToken(String accessToken) {
        if (accessToken == null || accessToken.isBlank()) {
            return Optional.empty();
        }
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(secretKey)
                    .build()
                    .parseSignedClaims(accessToken.trim())
                    .getPayload();
            long userId = Long.parseLong(claims.getSubject());
            String username = claims.get("username", String.class);
            return Optional.of(new VerifiedClaims(userId, username));
        } catch (JwtException | IllegalArgumentException ex) {
            return Optional.empty();
        }
    }

    @Override
    public TokenPair refresh(String refreshToken) {
        String key = REFRESH_PREFIX + refreshToken;
        String stored = redis.opsForValue().getAndDelete(key);
        if (stored == null || stored.isBlank()) {
            throw new DomainException(ErrorCode.UNAUTHORIZED, "Refresh token 无效或已过期");
        }
        int sep = stored.indexOf('|');
        long userId = Long.parseLong(stored.substring(0, sep));
        String username = stored.substring(sep + 1);
        return issueTokenPair(userId, username);
    }

    @Override
    public void revokeRefreshToken(String refreshToken) {
        redis.delete(REFRESH_PREFIX + refreshToken);
    }
}
