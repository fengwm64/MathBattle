package com.mathbattle.domain.port;

import java.util.Optional;

public interface TokenServicePort {

    record TokenPair(String accessToken, String refreshToken, long expiresInSec) {
    }

    record VerifiedClaims(long userId, String username) {
    }

    TokenPair issueTokenPair(long userId, String username);

    Optional<VerifiedClaims> verifyAccessToken(String accessToken);

    TokenPair refresh(String refreshToken);

    void revokeRefreshToken(String refreshToken);
}
