package com.mathbattle.infra.persistence.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

@TableName("ranked_playlist")
public class RankedPlaylistEntity {
    @TableId
    private Integer id;
    private String playlistCode;
    private String playlistName;
    private String description;
    private String requiredCapabilitiesJson;
    private Integer questionCount;
    private Integer sortOrder;
    private Boolean enabled;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public String getPlaylistCode() { return playlistCode; }
    public void setPlaylistCode(String playlistCode) { this.playlistCode = playlistCode; }
    public String getPlaylistName() { return playlistName; }
    public void setPlaylistName(String playlistName) { this.playlistName = playlistName; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getRequiredCapabilitiesJson() { return requiredCapabilitiesJson; }
    public void setRequiredCapabilitiesJson(String requiredCapabilitiesJson) { this.requiredCapabilitiesJson = requiredCapabilitiesJson; }
    public Integer getQuestionCount() { return questionCount; }
    public void setQuestionCount(Integer questionCount) { this.questionCount = questionCount; }
    public Integer getSortOrder() { return sortOrder; }
    public void setSortOrder(Integer sortOrder) { this.sortOrder = sortOrder; }
    public Boolean getEnabled() { return enabled; }
    public void setEnabled(Boolean enabled) { this.enabled = enabled; }
}
