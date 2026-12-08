package com.mathbattle.infra.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mathbattle.infra.persistence.entity.BattleRecordEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Mapper
public interface BattleRecordMapper extends BaseMapper<BattleRecordEntity> {

    @Update("UPDATE battle_record SET status = 'ABORTED', finish_reason = 'COMMIT_ABORTED', confirmed_at_ms = NULL " +
            "WHERE runtime_generation < #{newGen} AND status = 'INIT'")
    int closeOldInitAsCommitAborted(@Param("newGen") long newGen);

    @Update("UPDATE battle_record SET status = 'NO_CONTEST', finish_reason = 'REDIS_RESET', " +
            "confirmed_at_ms = ROUND(UNIX_TIMESTAMP(CURRENT_TIMESTAMP(3)) * 1000), " +
            "finished_at = CURRENT_TIMESTAMP(3) " +
            "WHERE runtime_generation < #{newGen} AND status = 'ACTIVE'")
    int closeOldActiveAsNoContest(@Param("newGen") long newGen);

    @Select("SELECT ROUND(UNIX_TIMESTAMP(CURRENT_TIMESTAMP(3)) * 1000)")
    long selectUtcNowMs();

    @Select("SELECT * FROM battle_record WHERE attempt_id = #{attemptId} LIMIT 1")
    BattleRecordEntity selectByAttemptId(@Param("attemptId") String attemptId);

    @Select("SELECT * FROM battle_record WHERE id = #{id} FOR UPDATE")
    BattleRecordEntity selectByIdForUpdate(@Param("id") long id);

    @Update("""
            UPDATE battle_record
            SET status = 'ACTIVE', started_at = #{startedAt}
            WHERE id = #{id} AND status = 'INIT' AND runtime_generation = #{runtimeGen}
            """)
    int promoteInitToActive(@Param("id") long id,
                            @Param("runtimeGen") long runtimeGen,
                            @Param("startedAt") LocalDateTime startedAt);

    @Update("""
            UPDATE battle_record
            SET status = 'ABORTED',
                finish_reason = #{finishReason},
                confirmed_at_ms = #{confirmedAtMs},
                finished_at = #{finishedAt}
            WHERE id = #{id} AND status IN ('INIT', 'ACTIVE')
            """)
    int finalizeAborted(@Param("id") long id,
                        @Param("finishReason") String finishReason,
                        @Param("confirmedAtMs") Long confirmedAtMs,
                        @Param("finishedAt") LocalDateTime finishedAt);

    @Update("""
            UPDATE battle_record
            SET status = 'FINISHED',
                finish_reason = #{finishReason},
                confirmed_at_ms = #{confirmedAtMs},
                player1_score = #{p1Score},
                player2_score = #{p2Score},
                player1_time_ms = #{p1TimeMs},
                player2_time_ms = #{p2TimeMs},
                winner_id = #{winnerId},
                p1_rating_delta = #{p1RatingDelta},
                p2_rating_delta = #{p2RatingDelta},
                finished_at = #{finishedAt}
            WHERE id = #{id} AND status IN ('ACTIVE', 'INIT')
            """)
    int finalizeFinished(@Param("id") long id,
                         @Param("finishReason") String finishReason,
                         @Param("confirmedAtMs") long confirmedAtMs,
                         @Param("p1Score") int p1Score,
                         @Param("p2Score") int p2Score,
                         @Param("p1TimeMs") int p1TimeMs,
                         @Param("p2TimeMs") int p2TimeMs,
                         @Param("winnerId") Long winnerId,
                         @Param("p1RatingDelta") BigDecimal p1RatingDelta,
                         @Param("p2RatingDelta") BigDecimal p2RatingDelta,
                         @Param("finishedAt") LocalDateTime finishedAt);

    @Select("""
            SELECT * FROM (
                SELECT * FROM battle_record
                WHERE player1_id = #{userId} AND player1_ticket_id = #{ticketId}
                  AND (confirmed_at_ms IS NOT NULL OR status = 'ACTIVE')
                UNION ALL
                SELECT * FROM battle_record
                WHERE player2_id = #{userId} AND player2_id <> 0 AND player2_ticket_id = #{ticketId}
                  AND (confirmed_at_ms IS NOT NULL OR status = 'ACTIVE')
            ) t
            ORDER BY (t.confirmed_at_ms IS NOT NULL) DESC, t.id DESC
            LIMIT 1
            """)
    BattleRecordEntity findExactByUserAndTicket(@Param("userId") long userId,
                                                @Param("ticketId") String ticketId);

    @Select("""
            SELECT * FROM (
                SELECT * FROM battle_record
                WHERE player1_id = #{userId}
                  AND confirmed_at_ms IS NOT NULL
                  AND confirmed_at_ms > (ROUND(UNIX_TIMESTAMP(CURRENT_TIMESTAMP(3)) * 1000) - 600000)
                UNION ALL
                SELECT * FROM battle_record
                WHERE player2_id = #{userId} AND player2_id <> 0
                  AND confirmed_at_ms IS NOT NULL
                  AND confirmed_at_ms > (ROUND(UNIX_TIMESTAMP(CURRENT_TIMESTAMP(3)) * 1000) - 600000)
            ) t
            ORDER BY t.id DESC
            LIMIT 1
            """)
    BattleRecordEntity findRecentConfirmedStrict10Min(@Param("userId") long userId);

    @Select("""
            SELECT COUNT(*) FROM (
                SELECT id FROM battle_record
                WHERE player1_id = #{userId} AND confirmed_at_ms IS NOT NULL
                UNION ALL
                SELECT id FROM battle_record
                WHERE player2_id = #{userId} AND player2_id <> 0 AND confirmed_at_ms IS NOT NULL
            ) t
            """)
    long countUserHistory(@Param("userId") long userId);

    @Select("""
            SELECT t.id, t.battle_type, t.mode_id, t.playlist_id, t.status, t.finish_reason,
                   t.player1_id, t.player2_id, t.player1_score, t.player2_score,
                   t.winner_id, t.p1_rating_delta, t.p2_rating_delta, t.confirmed_at_ms, t.finished_at,
                   gm.mode_name, rp.playlist_name,
                   opp.username AS opp_username, opp.avatar_key AS opp_avatar_key
            FROM (
                SELECT id, battle_type, mode_id, playlist_id, status, finish_reason,
                       player1_id, player2_id, player1_score, player2_score,
                       winner_id, p1_rating_delta, p2_rating_delta, confirmed_at_ms, finished_at,
                       player2_id AS opp_id
                FROM battle_record
                WHERE player1_id = #{userId} AND confirmed_at_ms IS NOT NULL
                UNION ALL
                SELECT id, battle_type, mode_id, playlist_id, status, finish_reason,
                       player1_id, player2_id, player1_score, player2_score,
                       winner_id, p1_rating_delta, p2_rating_delta, confirmed_at_ms, finished_at,
                       player1_id AS opp_id
                FROM battle_record
                WHERE player2_id = #{userId} AND player2_id <> 0 AND confirmed_at_ms IS NOT NULL
            ) t
            LEFT JOIN game_mode gm ON t.mode_id = gm.id
            LEFT JOIN ranked_playlist rp ON t.playlist_id = rp.id
            LEFT JOIN sys_user opp ON t.opp_id = opp.id
            ORDER BY t.id DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<Map<String, Object>> findUserHistoryPage(@Param("userId") long userId,
                                                  @Param("limit") int limit,
                                                  @Param("offset") int offset);
}
