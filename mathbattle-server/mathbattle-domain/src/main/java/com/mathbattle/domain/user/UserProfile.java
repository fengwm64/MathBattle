package com.mathbattle.domain.user;

import java.time.Instant;
import java.time.LocalDate;

public record UserProfile(
        long id,
        String wechatOpenid,
        String username,
        String avatarKey,
        int currentTierId,
        UserRatingState ratingState,
        long exp,
        long coins,
        LocalDate botRewardDate,
        int botRewardCount,
        int creditScore,
        UserStatus status,
        Instant lastActiveAt
) {
}
