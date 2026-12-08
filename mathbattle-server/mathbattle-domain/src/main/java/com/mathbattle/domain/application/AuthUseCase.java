package com.mathbattle.domain.application;

import com.mathbattle.domain.common.DomainException;
import com.mathbattle.domain.common.ErrorCode;
import com.mathbattle.domain.port.LeaderboardPort;
import com.mathbattle.domain.port.ObjectStoragePort;
import com.mathbattle.domain.port.TokenServicePort;
import com.mathbattle.domain.port.UserRepositoryPort;
import com.mathbattle.domain.port.WeChatAuthPort;
import com.mathbattle.domain.user.UserProfile;
import com.mathbattle.domain.user.UserStatus;

import java.time.Instant;
import java.util.Optional;

public final class AuthUseCase {
    private final UserRepositoryPort userRepo;
    private final WeChatAuthPort weChatAuth;
    private final TokenServicePort tokenService;
    private final ObjectStoragePort objectStorage;
    private final LeaderboardPort leaderboard;
    private final boolean devMockEnabled;

    public AuthUseCase(
            UserRepositoryPort userRepo,
            WeChatAuthPort weChatAuth,
            TokenServicePort tokenService,
            ObjectStoragePort objectStorage,
            LeaderboardPort leaderboard,
            boolean devMockEnabled
    ) {
        this.userRepo = userRepo;
        this.weChatAuth = weChatAuth;
        this.tokenService = tokenService;
        this.objectStorage = objectStorage;
        this.leaderboard = leaderboard;
        this.devMockEnabled = devMockEnabled;
    }

    public record LoginResult(
            boolean newUser,
            TokenServicePort.TokenPair tokens,
            UserProfile profile,
            String resolvedAvatarUrl
    ) {
    }

    public LoginResult wxLogin(String code) {
        if (code == null || code.isBlank()) {
            throw new DomainException(ErrorCode.BAD_REQUEST, "微信登录 code 不能为空");
        }
        WeChatAuthPort.WeChatSession session = weChatAuth.exchangeCode(code.trim());
        return loginByOpenid(session.openid(), null);
    }

    public LoginResult mockLogin(String mockUserKey, String customUsername) {
        if (!devMockEnabled) {
            throw new DomainException(ErrorCode.FORBIDDEN, "当前环境未开启 Mock 登录");
        }
        if (mockUserKey == null || mockUserKey.isBlank()) {
            throw new DomainException(ErrorCode.BAD_REQUEST, "mockUserKey 不能为空");
        }
        String openid = "mock:" + mockUserKey.trim();
        return loginByOpenid(openid, customUsername);
    }

    private LoginResult loginByOpenid(String openid, String preferredName) {
        Optional<UserProfile> existing = userRepo.findByOpenid(openid);
        boolean isNew = existing.isEmpty();
        UserProfile profile;
        if (isNew) {
            String initialName = (preferredName != null && !preferredName.isBlank())
                    ? preferredName.trim()
                    : "小小数学家";
            profile = userRepo.createUser(openid, initialName, 1);
            leaderboard.upsertIfNewer(
                    profile.id(),
                    profile.ratingState().rating(),
                    profile.ratingState().ratingRevision(),
                    Instant.now()
            );
        } else {
            profile = existing.get();
            if (profile.status() == UserStatus.BANNED) {
                throw new DomainException(ErrorCode.FORBIDDEN, "账号已被封禁");
            }
        }

        TokenServicePort.TokenPair tokens = tokenService.issueTokenPair(profile.id(), profile.username());
        String avatarUrl = profile.avatarKey() == null || profile.avatarKey().isBlank()
                ? ""
                : objectStorage.resolveObjectUrl(profile.avatarKey());
        return new LoginResult(isNew, tokens, profile, avatarUrl);
    }

    public TokenServicePort.TokenPair refresh(String refreshToken) {
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new DomainException(ErrorCode.UNAUTHORIZED, "Refresh token 不能为空");
        }
        TokenServicePort.TokenPair pair = tokenService.refresh(refreshToken.trim());
        Optional<TokenServicePort.VerifiedClaims> claims = tokenService.verifyAccessToken(pair.accessToken());
        if (claims.isPresent()) {
            Optional<UserProfile> profile = userRepo.findById(claims.get().userId());
            if (profile.isPresent() && profile.get().status() == UserStatus.BANNED) {
                tokenService.revokeRefreshToken(pair.refreshToken());
                throw new DomainException(ErrorCode.FORBIDDEN, "账号已被封禁");
            }
        }
        return pair;
    }

    public void logout(String refreshToken) {
        if (refreshToken != null && !refreshToken.isBlank()) {
            tokenService.revokeRefreshToken(refreshToken.trim());
        }
    }
}
