package com.mathbattle.infra.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

@TableName("battle_answer_detail")
public class BattleAnswerDetailEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long battleId;
    private Long userId;
    private Integer questionIndex;
    private Integer modeId;
    private String pedagogicalFingerprint;
    private String questionContent;
    private String correctAnswer;
    private String lastUserAnswer;
    private Boolean isCorrect;
    private Integer attemptCount;
    private Integer errorCount;
    private Integer responseTimeMs;
    private LocalDateTime answeredAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getBattleId() { return battleId; }
    public void setBattleId(Long battleId) { this.battleId = battleId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public Integer getQuestionIndex() { return questionIndex; }
    public void setQuestionIndex(Integer questionIndex) { this.questionIndex = questionIndex; }
    public Integer getModeId() { return modeId; }
    public void setModeId(Integer modeId) { this.modeId = modeId; }
    public String getPedagogicalFingerprint() { return pedagogicalFingerprint; }
    public void setPedagogicalFingerprint(String pedagogicalFingerprint) { this.pedagogicalFingerprint = pedagogicalFingerprint; }
    public String getQuestionContent() { return questionContent; }
    public void setQuestionContent(String questionContent) { this.questionContent = questionContent; }
    public String getCorrectAnswer() { return correctAnswer; }
    public void setCorrectAnswer(String correctAnswer) { this.correctAnswer = correctAnswer; }
    public String getLastUserAnswer() { return lastUserAnswer; }
    public void setLastUserAnswer(String lastUserAnswer) { this.lastUserAnswer = lastUserAnswer; }
    public Boolean getIsCorrect() { return isCorrect; }
    public void setIsCorrect(Boolean isCorrect) { this.isCorrect = isCorrect; }
    public Integer getAttemptCount() { return attemptCount; }
    public void setAttemptCount(Integer attemptCount) { this.attemptCount = attemptCount; }
    public Integer getErrorCount() { return errorCount; }
    public void setErrorCount(Integer errorCount) { this.errorCount = errorCount; }
    public Integer getResponseTimeMs() { return responseTimeMs; }
    public void setResponseTimeMs(Integer responseTimeMs) { this.responseTimeMs = responseTimeMs; }
    public LocalDateTime getAnsweredAt() { return answeredAt; }
    public void setAnsweredAt(LocalDateTime answeredAt) { this.answeredAt = answeredAt; }
}
