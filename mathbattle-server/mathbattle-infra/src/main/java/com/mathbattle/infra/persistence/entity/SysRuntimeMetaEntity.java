package com.mathbattle.infra.persistence.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

@TableName("sys_runtime_meta")
public class SysRuntimeMetaEntity {
    @TableId
    private Integer id;
    private Long runtimeGeneration;
    private String redisRunId;
    private String redisReplId;
    private Long recoveryEpoch;
    private String recoveryState;
    private LocalDateTime updatedAt;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public Long getRuntimeGeneration() { return runtimeGeneration; }
    public void setRuntimeGeneration(Long runtimeGeneration) { this.runtimeGeneration = runtimeGeneration; }
    public String getRedisRunId() { return redisRunId; }
    public void setRedisRunId(String redisRunId) { this.redisRunId = redisRunId; }
    public String getRedisReplId() { return redisReplId; }
    public void setRedisReplId(String redisReplId) { this.redisReplId = redisReplId; }
    public Long getRecoveryEpoch() { return recoveryEpoch; }
    public void setRecoveryEpoch(Long recoveryEpoch) { this.recoveryEpoch = recoveryEpoch; }
    public String getRecoveryState() { return recoveryState; }
    public void setRecoveryState(String recoveryState) { this.recoveryState = recoveryState; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
