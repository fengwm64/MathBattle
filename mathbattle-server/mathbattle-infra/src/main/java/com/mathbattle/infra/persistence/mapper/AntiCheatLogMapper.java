package com.mathbattle.infra.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mathbattle.infra.persistence.entity.AntiCheatLogEntity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface AntiCheatLogMapper extends BaseMapper<AntiCheatLogEntity> {

    @Insert("""
            INSERT IGNORE INTO anti_cheat_log
                (battle_id, user_id, rule_code, severity, evidence_json, review_status)
            VALUES
                (#{battleId}, #{userId}, #{ruleCode}, #{severity}, #{evidenceJson}, 'OPEN')
            """)
    int insertIgnore(
            @Param("battleId") long battleId,
            @Param("userId") long userId,
            @Param("ruleCode") String ruleCode,
            @Param("severity") String severity,
            @Param("evidenceJson") String evidenceJson
    );
}
