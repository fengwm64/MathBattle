package com.mathbattle.infra.persistence.adapter;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.mathbattle.domain.port.UserRepositoryPort;
import com.mathbattle.domain.user.DefaultIdentityPolicy;
import com.mathbattle.domain.user.UserProfile;
import com.mathbattle.domain.user.UserRatingState;
import com.mathbattle.domain.user.UserStatus;
import com.mathbattle.infra.persistence.UtcTime;
import com.mathbattle.infra.persistence.entity.SysUserEntity;
import com.mathbattle.infra.persistence.mapper.SysUserMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

@Repository
public class MyBatisUserRepositoryAdapter implements UserRepositoryPort {
    private final SysUserMapper userMapper;

    public MyBatisUserRepositoryAdapter(SysUserMapper userMapper) {
        this.userMapper = userMapper;
    }

    @Override
    public Optional<UserProfile> findById(long userId) {
        return Optional.ofNullable(userMapper.selectById(userId)).map(this::toDomain);
    }

    @Override
    public Optional<UserProfile> findByOpenid(String openid) {
        return Optional.ofNullable(userMapper.findByOpenid(openid)).map(this::toDomain);
    }

    @Override
    public UserProfile createUser(String openid, String defaultUsername, String defaultAvatarKey, int defaultTierId) {
        LocalDateTime nowUtc = LocalDateTime.now(ZoneOffset.UTC);
        SysUserEntity entity = new SysUserEntity();
        entity.setWechatOpenid(openid);
        entity.setUsername(defaultUsername);
        String resolvedAvatarKey = (defaultAvatarKey != null && !defaultAvatarKey.isBlank())
                ? defaultAvatarKey.trim()
                : DefaultIdentityPolicy.randomPresetAvatarKey();
        entity.setAvatarKey(resolvedAvatarKey);
        entity.setCurrentTierId(defaultTierId);
        entity.setRating(BigDecimal.valueOf(UserRatingState.INITIAL_RATING));
        entity.setRatingRd(BigDecimal.valueOf(UserRatingState.INITIAL_RD));
        entity.setRatingVol(BigDecimal.valueOf(UserRatingState.INITIAL_VOL));
        entity.setRatingRevision(0L);
        entity.setTotalGames(0);
        entity.setWinGames(0);
        entity.setExp(0L);
        entity.setCoins(0L);
        entity.setBotRewardCount(0);
        entity.setCreditScore(100);
        entity.setStatus(UserStatus.NORMAL.code());
        entity.setLastActiveAt(nowUtc);
        entity.setVersion(0);
        userMapper.insert(entity);

        if ("小小数学家".equals(defaultUsername)) {
            String suffixed = "小小数学家_" + entity.getId();
            userMapper.update(null, new LambdaUpdateWrapper<SysUserEntity>()
                    .eq(SysUserEntity::getId, entity.getId())
                    .set(SysUserEntity::getUsername, suffixed));
            entity.setUsername(suffixed);
        }
        return toDomain(entity);
    }

    @Override
    public boolean updateProfile(long userId, String username, String avatarKey, Integer currentTierId) {
        LambdaUpdateWrapper<SysUserEntity> wrapper = new LambdaUpdateWrapper<SysUserEntity>()
                .eq(SysUserEntity::getId, userId)
                .set(SysUserEntity::getLastActiveAt, LocalDateTime.now(ZoneOffset.UTC));

        if (username != null) {
            wrapper.set(SysUserEntity::getUsername, username);
        }
        if (avatarKey != null) {
            wrapper.set(SysUserEntity::getAvatarKey, avatarKey);
        }
        if (currentTierId != null) {
            wrapper.set(SysUserEntity::getCurrentTierId, currentTierId);
        }
        return userMapper.update(null, wrapper) > 0;
    }

    @Override
    public List<UserRatingState> listAllUsersForLeaderboard() {
        return userMapper.selectAllForLeaderboard().stream()
                .map(this::toRatingState)
                .toList();
    }

    private UserProfile toDomain(SysUserEntity e) {
        return new UserProfile(
                e.getId(),
                e.getWechatOpenid(),
                e.getUsername(),
                e.getAvatarKey() != null ? e.getAvatarKey() : "",
                e.getCurrentTierId() != null ? e.getCurrentTierId() : 1,
                toRatingState(e),
                e.getExp() != null ? e.getExp() : 0L,
                e.getCoins() != null ? e.getCoins() : 0L,
                e.getBotRewardDate(),
                e.getBotRewardCount() != null ? e.getBotRewardCount() : 0,
                e.getCreditScore() != null ? e.getCreditScore() : 100,
                UserStatus.fromCode(e.getStatus() != null ? e.getStatus() : 0),
                UtcTime.fromUtcLocalDateTime(e.getLastActiveAt())
        );
    }

    private UserRatingState toRatingState(SysUserEntity e) {
        Instant lastRanked = UtcTime.fromUtcLocalDateTime(e.getLastRankedAt());
        return new UserRatingState(
                e.getId(),
                e.getRating() != null ? e.getRating().doubleValue() : UserRatingState.INITIAL_RATING,
                e.getRatingRd() != null ? e.getRatingRd().doubleValue() : UserRatingState.INITIAL_RD,
                e.getRatingVol() != null ? e.getRatingVol().doubleValue() : UserRatingState.INITIAL_VOL,
                lastRanked != null ? lastRanked.toEpochMilli() : null,
                e.getRatingRevision() != null ? e.getRatingRevision() : 0L,
                e.getTotalGames() != null ? e.getTotalGames() : 0,
                e.getWinGames() != null ? e.getWinGames() : 0
        );
    }
}
