package com.mathbattle.domain.user;

import com.mathbattle.domain.application.AuthUseCase;
import com.mathbattle.domain.application.UserProfileUseCase;
import com.mathbattle.domain.common.DomainException;
import com.mathbattle.domain.port.BattleHistoryPort;
import com.mathbattle.domain.port.LeaderboardPort;
import com.mathbattle.domain.port.ObjectStoragePort;
import com.mathbattle.domain.port.TokenServicePort;
import com.mathbattle.domain.port.UserRepositoryPort;
import com.mathbattle.domain.port.WeChatAuthPort;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DefaultIdentityPolicyTest {

    @Test
    void presetAvatarValidationAndClientPathMapping() {
        for (int i = 1; i <= DefaultIdentityPolicy.PRESET_AVATAR_COUNT; i++) {
            String key = "preset:avatar-" + i;
            assertTrue(DefaultIdentityPolicy.isPresetAvatarKey(key));
            assertEquals("/assets/avatars/avatar-" + i + ".png", DefaultIdentityPolicy.toClientAvatarPath(key));
        }
        assertFalse(DefaultIdentityPolicy.isPresetAvatarKey("preset:avatar-0"));
        assertFalse(DefaultIdentityPolicy.isPresetAvatarKey("preset:avatar-9"));
        assertFalse(DefaultIdentityPolicy.isPresetAvatarKey("avatars/1/foo.png"));
        assertFalse(DefaultIdentityPolicy.isPresetAvatarKey("../secret"));
        assertEquals("/assets/avatars/avatar-1.png", DefaultIdentityPolicy.avatarPathForSeed(0));
        assertEquals("/assets/avatars/avatar-8.png", DefaultIdentityPolicy.avatarPathForSeed(-1));
    }

    @Test
    void randomNicknameProducesNaturalChineseNameAndDetectsLegacyDefaults() {
        for (int i = 0; i < 20; i++) {
            String name = DefaultIdentityPolicy.randomNickname();
            assertTrue(name.length() >= 4 && name.length() <= 10, "Unexpected nickname length: " + name);
            assertFalse(DefaultIdentityPolicy.isLegacyDefaultName(name));
        }
        assertTrue(DefaultIdentityPolicy.isLegacyDefaultName(""));
        assertTrue(DefaultIdentityPolicy.isLegacyDefaultName("口算选手"));
        assertTrue(DefaultIdentityPolicy.isLegacyDefaultName("小小数学家"));
        assertTrue(DefaultIdentityPolicy.isLegacyDefaultName("小小数学家_42"));
    }

    @Test
    void authUseCaseAssignsRandomIdentityOnSignupAndUpgradesLegacyMockUser() {
        InMemoryUserRepo repo = new InMemoryUserRepo();
        FakeObjectStorage storage = new FakeObjectStorage();
        AuthUseCase auth = new AuthUseCase(repo, new FakeWeChatAuth(), new FakeTokenService(), storage, new FakeLeaderboard(), true);

        AuthUseCase.LoginResult res = auth.mockLogin("fresh-player", "");
        assertTrue(res.newUser());
        assertFalse(DefaultIdentityPolicy.isLegacyDefaultName(res.profile().username()));
        assertTrue(DefaultIdentityPolicy.isPresetAvatarKey(res.profile().avatarKey()));
        assertTrue(res.resolvedAvatarUrl().startsWith("/assets/avatars/avatar-"));

        UserProfile legacy = repo.createUser("mock:legacy-user", "口算选手", "", 1);
        AuthUseCase.LoginResult upgraded = auth.mockLogin("legacy-user", "");
        assertFalse(upgraded.newUser());
        assertEquals(legacy.id(), upgraded.profile().id());
        assertNotEquals("口算选手", upgraded.profile().username());
        assertTrue(DefaultIdentityPolicy.isPresetAvatarKey(upgraded.profile().avatarKey()));
        assertTrue(upgraded.resolvedAvatarUrl().startsWith("/assets/avatars/avatar-"));
    }

    @Test
    void userProfileUseCaseAllowsPresetAvatarsAndRejectsArbitraryKeys() {
        InMemoryUserRepo repo = new InMemoryUserRepo();
        FakeObjectStorage storage = new FakeObjectStorage();
        UserProfileUseCase uc = new UserProfileUseCase(repo, new FakeLeaderboard(), storage, new FakeHistory());
        UserProfile p = repo.createUser("wx:u1", "星光小狐", "preset:avatar-1", 1);

        UserProfileUseCase.ProfileView updated = uc.updateProfile(p.id(), "极光团子", "preset:avatar-6", null);
        assertEquals("极光团子", updated.profile().username());
        assertEquals("preset:avatar-6", updated.profile().avatarKey());
        assertEquals("/assets/avatars/avatar-6.png", updated.avatarUrl());

        UserProfileUseCase.ProfileView uploaded = uc.updateProfile(p.id(), null, "avatars/" + p.id() + "/custom.png", null);
        assertEquals("https://cdn.local/avatars/" + p.id() + "/custom.png", uploaded.avatarUrl());

        assertThrows(DomainException.class, () -> uc.updateProfile(p.id(), null, "preset:avatar-99", null));
        assertThrows(DomainException.class, () -> uc.updateProfile(p.id(), null, "avatars/999/other.png", null));
    }

    private static final class InMemoryUserRepo implements UserRepositoryPort {
        private final AtomicLong seq = new AtomicLong(100);
        private final Map<Long, UserProfile> byId = new ConcurrentHashMap<>();
        private final Map<String, UserProfile> byOpenid = new ConcurrentHashMap<>();

        @Override
        public Optional<UserProfile> findById(long userId) {
            return Optional.ofNullable(byId.get(userId));
        }

        @Override
        public Optional<UserProfile> findByOpenid(String openid) {
            return Optional.ofNullable(byOpenid.get(openid));
        }

        @Override
        public UserProfile createUser(String openid, String defaultUsername, String defaultAvatarKey, int defaultTierId) {
            long id = seq.incrementAndGet();
            UserRatingState rs = new UserRatingState(
                    id, UserRatingState.INITIAL_RATING, UserRatingState.INITIAL_RD,
                    UserRatingState.INITIAL_VOL, null, 0L, 0, 0
            );
            UserProfile p = new UserProfile(
                    id, openid, defaultUsername, defaultAvatarKey == null ? "" : defaultAvatarKey,
                    defaultTierId, rs, 0L, 0L, null, 0, 100, UserStatus.NORMAL, Instant.now()
            );
            byId.put(id, p);
            byOpenid.put(openid, p);
            return p;
        }

        @Override
        public boolean updateProfile(long userId, String username, String avatarKey, Integer currentTierId) {
            UserProfile cur = byId.get(userId);
            if (cur == null) return false;
            UserProfile next = new UserProfile(
                    cur.id(),
                    cur.wechatOpenid(),
                    username != null ? username : cur.username(),
                    avatarKey != null ? avatarKey : cur.avatarKey(),
                    currentTierId != null ? currentTierId : cur.currentTierId(),
                    cur.ratingState(),
                    cur.exp(), cur.coins(), cur.botRewardDate(), cur.botRewardCount(),
                    cur.creditScore(), cur.status(), Instant.now()
            );
            byId.put(userId, next);
            byOpenid.put(next.wechatOpenid(), next);
            return true;
        }

        @Override
        public List<UserRatingState> listAllUsersForLeaderboard() {
            return List.of();
        }
    }

    private static final class FakeObjectStorage implements ObjectStoragePort {
        @Override
        public AvatarPresign createAvatarUploadPresign(long userId, String contentType, long contentLengthBytes) {
            throw new UnsupportedOperationException();
        }

        @Override
        public String resolveObjectUrl(String objectKey) {
            return "https://cdn.local/" + objectKey;
        }

        @Override
        public ModelMetadata getLatestModelMetadata() {
            throw new UnsupportedOperationException();
        }
    }

    private static final class FakeWeChatAuth implements WeChatAuthPort {
        @Override
        public WeChatSession exchangeCode(String code) {
            return new WeChatSession("wx:" + code, "sess");
        }
    }

    private static final class FakeTokenService implements TokenServicePort {
        @Override
        public TokenPair issueTokenPair(long userId, String username) {
            return new TokenPair("acc-" + userId, "ref-" + userId, 3600);
        }

        @Override
        public Optional<VerifiedClaims> verifyAccessToken(String accessToken) {
            return Optional.empty();
        }

        @Override
        public TokenPair refresh(String refreshToken) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void revokeRefreshToken(String refreshToken) {
        }
    }

    private static final class FakeLeaderboard implements LeaderboardPort {
        @Override
        public UserRankSummary getUserRank(long userId) {
            return new UserRankSummary(1, 1, 100.0, 5);
        }

        @Override
        public List<LeaderboardEntry> getTopGlobal(int limit) {
            return List.of();
        }

        @Override
        public void upsertIfNewer(long userId, double rating, long ratingRevision, Instant lastRankedAt) {
        }

        @Override
        public boolean isReady() {
            return true;
        }
    }

    private static final class FakeHistory implements BattleHistoryPort {
        @Override
        public HistoryPage findUserHistory(long userId, int page, int pageSize) {
            return new HistoryPage(List.of(), 0, page, pageSize, 0);
        }
    }
}
