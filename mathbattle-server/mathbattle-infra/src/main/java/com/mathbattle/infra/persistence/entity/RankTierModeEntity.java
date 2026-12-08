package com.mathbattle.infra.persistence.entity;

import com.baomidou.mybatisplus.annotation.TableName;

@TableName("rank_tier_mode")
public class RankTierModeEntity {
    private Integer tierId;
    private Integer modeId;

    public Integer getTierId() { return tierId; }
    public void setTierId(Integer tierId) { this.tierId = tierId; }
    public Integer getModeId() { return modeId; }
    public void setModeId(Integer modeId) { this.modeId = modeId; }
}
