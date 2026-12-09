package com.mathbattle.domain.port;

import com.mathbattle.domain.user.DefaultIdentityPolicy;
import com.mathbattle.domain.user.UserProfile;
import com.mathbattle.domain.user.UserRatingState;

import java.util.List;
import java.util.Optional;

public interface UserRepositoryPort {
    Optional<UserProfile> findById(long userId);

    Optional<UserProfile> findByOpenid(String openid);

    UserProfile createUser(String openid, String defaultUsername, String defaultAvatarKey, int defaultTierId);

    default UserProfile createUser(String openid, String defaultUsername, int defaultTierId) {
        return createUser(openid, defaultUsername, DefaultIdentityPolicy.randomPresetAvatarKey(), defaultTierId);
    }

    boolean updateProfile(long userId, String username, String avatarKey, Integer currentTierId);

    List<UserRatingState> listAllUsersForLeaderboard();
}
