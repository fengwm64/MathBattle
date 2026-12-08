package com.mathbattle.infra.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@TableName("sys_user")
public class SysUserEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String wechatOpenid;
    private String username;
    private String avatarKey;
    private Integer currentTierId;
    private BigDecimal rating;
    private BigDecimal ratingRd;
    private BigDecimal ratingVol;
    private LocalDateTime lastRankedAt;
    private Long ratingRevision;
    private Integer totalGames;
    private Integer winGames;
    private Long exp;
    private Long coins;
    private LocalDate botRewardDate;
    private Integer botRewardCount;
    private Integer creditScore;
    private Integer status;
    private LocalDateTime lastActiveAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private Integer version;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getWechatOpenid() { return wechatOpenid; }
    public void setWechatOpenid(String wechatOpenid) { this.wechatOpenid = wechatOpenid; }
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String getAvatarKey() { return avatarKey; }
    public void setAvatarKey(String avatarKey) { this.avatarKey = avatarKey; }
    public Integer getCurrentTierId() { return currentTierId; }
    public void setCurrentTierId(Integer currentTierId) { this.currentTierId = currentTierId; }
    public BigDecimal getRating() { return rating; }
    public void setRating(BigDecimal rating) { this.rating = rating; }
    public BigDecimal getRatingRd() { return ratingRd; }
    public void setRatingRd(BigDecimal ratingRd) { this.ratingRd = ratingRd; }
    public BigDecimal getRatingVol() { return ratingVol; }
    public void setRatingVol(BigDecimal ratingVol) { this.ratingVol = ratingVol; }
    public LocalDateTime getLastRankedAt() { return lastRankedAt; }
    public void setLastRankedAt(LocalDateTime lastRankedAt) { this.lastRankedAt = lastRankedAt; }
    public Long getRatingRevision() { return ratingRevision; }
    public void setRatingRevision(Long ratingRevision) { this.ratingRevision = ratingRevision; }
    public Integer getTotalGames() { return totalGames; }
    public void setTotalGames(Integer totalGames) { this.totalGames = totalGames; }
    public Integer getWinGames() { return winGames; }
    public void setWinGames(Integer winGames) { this.winGames = winGames; }
    public Long getExp() { return exp; }
    public void setExp(Long exp) { this.exp = exp; }
    public Long getCoins() { return coins; }
    public void setCoins(Long coins) { this.coins = coins; }
    public LocalDate getBotRewardDate() { return botRewardDate; }
    public void setBotRewardDate(LocalDate botRewardDate) { this.botRewardDate = botRewardDate; }
    public Integer getBotRewardCount() { return botRewardCount; }
    public void setBotRewardCount(Integer botRewardCount) { this.botRewardCount = botRewardCount; }
    public Integer getCreditScore() { return creditScore; }
    public void setCreditScore(Integer creditScore) { this.creditScore = creditScore; }
    public Integer getStatus() { return status; }
    public void setStatus(Integer status) { this.status = status; }
    public LocalDateTime getLastActiveAt() { return lastActiveAt; }
    public void setLastActiveAt(LocalDateTime lastActiveAt) { this.lastActiveAt = lastActiveAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
}
