package com.mathbattle.infra.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@TableName("battle_record")
public class BattleRecordEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String attemptId;
    private Boolean isRated;
    private Long runtimeGeneration;
    private Integer playlistId;
    private Integer modeId;
    private String battleType;
    private String status;
    private String finishReason;
    private Long confirmedAtMs;
    private Long player1Id;
    private Long player2Id;
    private String player1TicketId;
    private String player2TicketId;
    private Integer player1Score;
    private Integer player2Score;
    private Integer player1TimeMs;
    private Integer player2TimeMs;
    private Long winnerId;
    private BigDecimal p1RatingDelta;
    private BigDecimal p2RatingDelta;
    private String questionSnapshotJson;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private Integer version;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getAttemptId() { return attemptId; }
    public void setAttemptId(String attemptId) { this.attemptId = attemptId; }
    public Boolean getIsRated() { return isRated; }
    public void setIsRated(Boolean isRated) { this.isRated = isRated; }
    public Long getRuntimeGeneration() { return runtimeGeneration; }
    public void setRuntimeGeneration(Long runtimeGeneration) { this.runtimeGeneration = runtimeGeneration; }
    public Integer getPlaylistId() { return playlistId; }
    public void setPlaylistId(Integer playlistId) { this.playlistId = playlistId; }
    public Integer getModeId() { return modeId; }
    public void setModeId(Integer modeId) { this.modeId = modeId; }
    public String getBattleType() { return battleType; }
    public void setBattleType(String battleType) { this.battleType = battleType; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getFinishReason() { return finishReason; }
    public void setFinishReason(String finishReason) { this.finishReason = finishReason; }
    public Long getConfirmedAtMs() { return confirmedAtMs; }
    public void setConfirmedAtMs(Long confirmedAtMs) { this.confirmedAtMs = confirmedAtMs; }
    public Long getPlayer1Id() { return player1Id; }
    public void setPlayer1Id(Long player1Id) { this.player1Id = player1Id; }
    public Long getPlayer2Id() { return player2Id; }
    public void setPlayer2Id(Long player2Id) { this.player2Id = player2Id; }
    public String getPlayer1TicketId() { return player1TicketId; }
    public void setPlayer1TicketId(String player1TicketId) { this.player1TicketId = player1TicketId; }
    public String getPlayer2TicketId() { return player2TicketId; }
    public void setPlayer2TicketId(String player2TicketId) { this.player2TicketId = player2TicketId; }
    public Integer getPlayer1Score() { return player1Score; }
    public void setPlayer1Score(Integer player1Score) { this.player1Score = player1Score; }
    public Integer getPlayer2Score() { return player2Score; }
    public void setPlayer2Score(Integer player2Score) { this.player2Score = player2Score; }
    public Integer getPlayer1TimeMs() { return player1TimeMs; }
    public void setPlayer1TimeMs(Integer player1TimeMs) { this.player1TimeMs = player1TimeMs; }
    public Integer getPlayer2TimeMs() { return player2TimeMs; }
    public void setPlayer2TimeMs(Integer player2TimeMs) { this.player2TimeMs = player2TimeMs; }
    public Long getWinnerId() { return winnerId; }
    public void setWinnerId(Long winnerId) { this.winnerId = winnerId; }
    public BigDecimal getP1RatingDelta() { return p1RatingDelta; }
    public void setP1RatingDelta(BigDecimal p1RatingDelta) { this.p1RatingDelta = p1RatingDelta; }
    public BigDecimal getP2RatingDelta() { return p2RatingDelta; }
    public void setP2RatingDelta(BigDecimal p2RatingDelta) { this.p2RatingDelta = p2RatingDelta; }
    public String getQuestionSnapshotJson() { return questionSnapshotJson; }
    public void setQuestionSnapshotJson(String questionSnapshotJson) { this.questionSnapshotJson = questionSnapshotJson; }
    public LocalDateTime getStartedAt() { return startedAt; }
    public void setStartedAt(LocalDateTime startedAt) { this.startedAt = startedAt; }
    public LocalDateTime getFinishedAt() { return finishedAt; }
    public void setFinishedAt(LocalDateTime finishedAt) { this.finishedAt = finishedAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
}
