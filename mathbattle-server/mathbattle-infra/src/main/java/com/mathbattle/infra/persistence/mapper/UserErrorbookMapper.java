package com.mathbattle.infra.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mathbattle.infra.persistence.entity.UserErrorbookEntity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Mapper
public interface UserErrorbookMapper extends BaseMapper<UserErrorbookEntity> {

    @Insert("""
            INSERT INTO user_errorbook
                (user_id, mode_id, pedagogical_fingerprint, question_content, correct_answer,
                 last_wrong_answer, error_count, mastered, mastery_level, next_review_at, last_occurred_at)
            VALUES
                (#{userId}, #{modeId}, #{fingerprint}, #{content}, #{correctAnswer},
                 #{wrongAnswer}, 1, 0, 0, #{occurredAt}, #{occurredAt})
            ON DUPLICATE KEY UPDATE
                error_count = error_count + 1,
                last_wrong_answer = VALUES(last_wrong_answer),
                last_occurred_at = IF(VALUES(last_occurred_at) > last_occurred_at, VALUES(last_occurred_at), last_occurred_at),
                mastered = IF(last_reviewed_at IS NULL OR VALUES(last_occurred_at) > last_reviewed_at, 0, mastered),
                mastery_level = IF(last_reviewed_at IS NULL OR VALUES(last_occurred_at) > last_reviewed_at, 0, mastery_level),
                next_review_at = IF(last_reviewed_at IS NULL OR VALUES(last_occurred_at) > last_reviewed_at, VALUES(last_occurred_at), next_review_at)
            """)
    void upsertWrongAttempt(@Param("userId") long userId,
                            @Param("modeId") int modeId,
                            @Param("fingerprint") String fingerprint,
                            @Param("content") String content,
                            @Param("correctAnswer") String correctAnswer,
                            @Param("wrongAnswer") String wrongAnswer,
                            @Param("occurredAt") LocalDateTime occurredAt);

    @Update("""
            UPDATE user_errorbook
            SET mastery_level = IF(#{correct}, LEAST(mastery_level + 1, 5), 0),
                mastered = IF(#{correct} AND mastery_level >= 3, 1, 0),
                last_wrong_answer = IF(#{correct}, last_wrong_answer, #{submittedAnswer}),
                error_count = IF(#{correct}, error_count, error_count + 1),
                last_reviewed_at = #{reviewedAt},
                next_review_at = #{nextReviewAt}
            WHERE user_id = #{userId} AND pedagogical_fingerprint = #{fingerprint}
            """)
    int recordReviewOutcome(@Param("userId") long userId,
                            @Param("fingerprint") String fingerprint,
                            @Param("correct") boolean correct,
                            @Param("submittedAnswer") String submittedAnswer,
                            @Param("reviewedAt") LocalDateTime reviewedAt,
                            @Param("nextReviewAt") LocalDateTime nextReviewAt);

    @Update("""
            UPDATE user_errorbook
            SET mastered = 1, mastery_level = 5, last_reviewed_at = #{reviewedAt}
            WHERE user_id = #{userId} AND pedagogical_fingerprint = #{fingerprint}
            """)
    int markMastered(@Param("userId") long userId,
                     @Param("fingerprint") String fingerprint,
                     @Param("reviewedAt") LocalDateTime reviewedAt);

    @Select("""
            SELECT ue.*, gm.mode_name
            FROM user_errorbook ue
            LEFT JOIN game_mode gm ON ue.mode_id = gm.id
            WHERE ue.user_id = #{userId}
              AND (#{modeId} IS NULL OR ue.mode_id = #{modeId})
            ORDER BY ue.mastered ASC, ue.last_occurred_at DESC, ue.id DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<Map<String, Object>> selectPageWithMode(@Param("userId") long userId,
                                                 @Param("modeId") Integer modeId,
                                                 @Param("limit") int limit,
                                                 @Param("offset") int offset);

    @Select("""
            SELECT COUNT(*) FROM user_errorbook
            WHERE user_id = #{userId}
              AND (#{modeId} IS NULL OR mode_id = #{modeId})
            """)
    long countWithMode(@Param("userId") long userId, @Param("modeId") Integer modeId);

    @Select("""
            SELECT ue.mode_id, COALESCE(gm.mode_name, CONCAT('模式', ue.mode_id)) AS mode_name, COUNT(*) AS cnt
            FROM user_errorbook ue
            LEFT JOIN game_mode gm ON ue.mode_id = gm.id
            WHERE ue.user_id = #{userId} AND ue.mastered = 0
            GROUP BY ue.mode_id, gm.mode_name
            ORDER BY cnt DESC
            """)
    List<Map<String, Object>> countByModeUnmastered(@Param("userId") long userId);

    @Select("""
            SELECT ue.*, gm.mode_name
            FROM user_errorbook ue
            LEFT JOIN game_mode gm ON ue.mode_id = gm.id
            WHERE ue.user_id = #{userId} AND ue.mastered = 0
            ORDER BY ue.error_count DESC, ue.last_occurred_at DESC
            LIMIT 5
            """)
    List<Map<String, Object>> selectTopFrequent(@Param("userId") long userId);

    @Select("""
            SELECT ue.*, gm.mode_name
            FROM user_errorbook ue
            LEFT JOIN game_mode gm ON ue.mode_id = gm.id
            WHERE ue.user_id = #{userId}
              AND ue.mastered = 0
              AND (#{modeId} IS NULL OR ue.mode_id = #{modeId})
            ORDER BY COALESCE(ue.next_review_at, ue.last_occurred_at) ASC, ue.error_count DESC
            LIMIT #{limit}
            """)
    List<Map<String, Object>> selectPracticeCandidates(@Param("userId") long userId,
                                                       @Param("modeId") Integer modeId,
                                                       @Param("limit") int limit);
}
