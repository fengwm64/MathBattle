package com.mathbattle.domain.application;

import com.mathbattle.domain.common.DomainException;
import com.mathbattle.domain.common.ErrorCode;
import com.mathbattle.domain.port.BattleHistoryPort;
import com.mathbattle.domain.port.LeaderboardPort;
import com.mathbattle.domain.port.ObjectStoragePort;
import com.mathbattle.domain.port.UserRepositoryPort;
import com.mathbattle.domain.user.DefaultIdentityPolicy;
import com.mathbattle.domain.user.UserProfile;

public final class UserProfileUseCase {
    private final UserRepositoryPort userRepo;
    private final LeaderboardPort leaderboard;
    private final ObjectStoragePort objectStorage;
    private final BattleHistoryPort historyPort;

    public UserProfileUseCase(
            UserRepositoryPort userRepo,
            LeaderboardPort leaderboard,
            ObjectStoragePort objectStorage,
            BattleHistoryPort historyPort
    ) {
        this.userRepo = userRepo;
        this.leaderboard = leaderboard;
        this.objectStorage = objectStorage;
        this.historyPort = historyPort;
    }

    public record ProfileView(UserProfile profile, String avatarUrl) {
    }

    public record StatsView(
            UserProfile profile,
            LeaderboardPort.UserRankSummary rankSummary
    ) {
    }

    public ProfileView getProfile(long userId) {
        UserProfile profile = userRepo.findById(userId)
                .orElseThrow(() -> new DomainException(ErrorCode.NOT_FOUND, "用户不存在"));
        String avatarUrl = DefaultIdentityPolicy.resolveAvatarUrlOrSeed(
                profile.avatarKey(), profile.id(), objectStorage);
        return new ProfileView(profile, avatarUrl);
    }

    public StatsView getStats(long userId) {
        UserProfile profile = userRepo.findById(userId)
                .orElseThrow(() -> new DomainException(ErrorCode.NOT_FOUND, "用户不存在"));
        LeaderboardPort.UserRankSummary rankSummary = leaderboard.getUserRank(userId);
        return new StatsView(profile, rankSummary);
    }

    public ProfileView updateProfile(long userId, String username, String avatarKey, Integer currentTierId) {
        if (username != null) {
            String trimmed = username.trim();
            if (trimmed.length() < 2 || trimmed.length() > 20) {
                throw new DomainException(ErrorCode.BAD_REQUEST, "用户名长度应在2-20个字符之间");
            }
            username = trimmed;
        }
        if (avatarKey != null) {
            String trimmedKey = avatarKey.trim();
            String expectedPrefix = "avatars/" + userId + "/";
            boolean validPreset = DefaultIdentityPolicy.isPresetAvatarKey(trimmedKey);
            boolean validUpload = trimmedKey.startsWith(expectedPrefix) && !trimmedKey.contains("..");
            if (!validPreset && !validUpload) {
                throw new DomainException(ErrorCode.BAD_REQUEST, "非法的头像存储 Key，必须先通过预签名直传或选择预设头像");
            }
            avatarKey = trimmedKey;
        }
        if (currentTierId != null && (currentTierId < 1 || currentTierId > 8)) {
            throw new DomainException(ErrorCode.BAD_REQUEST, "无效的段位ID");
        }
        if (username == null && avatarKey == null && currentTierId == null) {
            throw new DomainException(ErrorCode.BAD_REQUEST, "未提供需要更新的字段");
        }

        boolean updated = userRepo.updateProfile(userId, username, avatarKey, currentTierId);
        if (!updated) {
            throw new DomainException(ErrorCode.NOT_FOUND, "用户不存在");
        }
        return getProfile(userId);
    }

    public ObjectStoragePort.AvatarPresign presignAvatarUpload(long userId, String contentType, long contentLengthBytes) {
        return objectStorage.createAvatarUploadPresign(userId, contentType, contentLengthBytes);
    }

    public BattleHistoryPort.HistoryPage getHistory(long userId, int page, int pageSize) {
        int safePage = Math.max(1, page);
        int safeSize = Math.min(50, Math.max(1, pageSize));
        return historyPort.findUserHistory(userId, safePage, safeSize);
    }
}
