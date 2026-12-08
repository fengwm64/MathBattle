package com.mathbattle.infra.persistence.entity;

import com.baomidou.mybatisplus.annotation.TableName;

@TableName("ranked_playlist_mode")
public class RankedPlaylistModeEntity {
    private Integer playlistId;
    private Integer modeId;

    public Integer getPlaylistId() { return playlistId; }
    public void setPlaylistId(Integer playlistId) { this.playlistId = playlistId; }
    public Integer getModeId() { return modeId; }
    public void setModeId(Integer modeId) { this.modeId = modeId; }
}
