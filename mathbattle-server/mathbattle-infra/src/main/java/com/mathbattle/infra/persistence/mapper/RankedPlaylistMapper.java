package com.mathbattle.infra.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mathbattle.infra.persistence.entity.RankedPlaylistEntity;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface RankedPlaylistMapper extends BaseMapper<RankedPlaylistEntity> {
}
