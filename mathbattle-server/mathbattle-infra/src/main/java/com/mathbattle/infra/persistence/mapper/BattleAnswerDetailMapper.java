package com.mathbattle.infra.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mathbattle.infra.persistence.entity.BattleAnswerDetailEntity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;

@Mapper
public interface BattleAnswerDetailMapper extends BaseMapper<BattleAnswerDetailEntity> {

    @Insert("""
            INSERT IGNORE INTO battle_answer_detail
                (battle_id, user_id, question_index, mode_id, pedagogical_fingerprint, question_content,
                 correct_answer, last_user_answer, is_correct, attempt_count, error_count, response_time_ms, answered_at)
            VALUES
                (#{battleId}, #{userId}, #{questionIndex}, #{modeId}, #{fingerprint}, #{questionContent},
                 #{correctAnswer}, #{lastUserAnswer}, #{isCorrect}, #{attemptCount}, #{errorCount}, #{responseTimeMs}, #{answeredAt})
            """)
    int insertIgnore(
            @Param("battleId") long battleId,
            @Param("userId") long userId,
            @Param("questionIndex") int questionIndex,
            @Param("modeId") int modeId,
            @Param("fingerprint") String fingerprint,
            @Param("questionContent") String questionContent,
            @Param("correctAnswer") String correctAnswer,
            @Param("lastUserAnswer") String lastUserAnswer,
            @Param("isCorrect") boolean isCorrect,
            @Param("attemptCount") int attemptCount,
            @Param("errorCount") int errorCount,
            @Param("responseTimeMs") int responseTimeMs,
            @Param("answeredAt") LocalDateTime answeredAt
    );
}
