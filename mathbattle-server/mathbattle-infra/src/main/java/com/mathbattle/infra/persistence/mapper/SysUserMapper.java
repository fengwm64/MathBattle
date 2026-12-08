package com.mathbattle.infra.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mathbattle.infra.persistence.entity.SysUserEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface SysUserMapper extends BaseMapper<SysUserEntity> {

    @Select("SELECT id, wechat_openid, username, avatar_key, current_tier_id, rating, rating_rd, rating_vol, " +
            "last_ranked_at, rating_revision, total_games, win_games, exp, coins, bot_reward_date, bot_reward_count, " +
            "credit_score, status, last_active_at, created_at, updated_at, version " +
            "FROM sys_user WHERE wechat_openid = #{openid} LIMIT 1")
    SysUserEntity findByOpenid(@Param("openid") String openid);

    @Select("SELECT id, rating, rating_rd, rating_vol, last_ranked_at, rating_revision, total_games, win_games " +
            "FROM sys_user WHERE status <> 2")
    List<SysUserEntity> selectAllForLeaderboard();

    @Select("""
            <script>
            SELECT id, wechat_openid, username, avatar_key, current_tier_id, rating, rating_rd, rating_vol,
                   last_ranked_at, rating_revision, total_games, win_games, exp, coins, bot_reward_date,
                   bot_reward_count, credit_score, status, last_active_at, created_at, updated_at, version
            FROM sys_user
            WHERE id IN
            <foreach item="id" collection="ids" open="(" separator="," close=")">
                #{id}
            </foreach>
            ORDER BY id ASC
            FOR UPDATE
            </script>
            """)
    List<SysUserEntity> selectByIdsOrderedForUpdate(@Param("ids") List<Long> ids);

    @Update("""
            UPDATE sys_user
            SET rating = #{rating},
                rating_rd = #{ratingRd},
                rating_vol = #{ratingVol},
                last_ranked_at = #{lastRankedAt},
                rating_revision = rating_revision + 1,
                total_games = total_games + 1,
                win_games = win_games + #{winInc},
                exp = exp + #{expGain},
                coins = coins + #{coinGain},
                last_active_at = #{lastRankedAt}
            WHERE id = #{userId}
            """)
    int updateAfterRankedBattle(
            @Param("userId") long userId,
            @Param("rating") BigDecimal rating,
            @Param("ratingRd") BigDecimal ratingRd,
            @Param("ratingVol") BigDecimal ratingVol,
            @Param("lastRankedAt") LocalDateTime lastRankedAt,
            @Param("winInc") int winInc,
            @Param("expGain") long expGain,
            @Param("coinGain") long coinGain
    );

    @Update("""
            UPDATE sys_user
            SET exp = exp + #{expGain},
                coins = coins + #{coinGain},
                bot_reward_date = #{rewardDate},
                bot_reward_count = #{rewardCount},
                last_active_at = #{activityAt}
            WHERE id = #{userId}
            """)
    int updateAfterBotPractice(
            @Param("userId") long userId,
            @Param("expGain") long expGain,
            @Param("coinGain") long coinGain,
            @Param("rewardDate") LocalDate rewardDate,
            @Param("rewardCount") int rewardCount,
            @Param("activityAt") LocalDateTime activityAt
    );
}
