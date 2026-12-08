package com.mathbattle.infra.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mathbattle.infra.persistence.entity.SysRuntimeMetaEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface SysRuntimeMetaMapper extends BaseMapper<SysRuntimeMetaEntity> {

    @Select("SELECT id, runtime_generation, redis_run_id, redis_repl_id, recovery_epoch, recovery_state, updated_at " +
            "FROM sys_runtime_meta WHERE id = 1 FOR SHARE")
    SysRuntimeMetaEntity selectForShare();

    @Select("SELECT id, runtime_generation, redis_run_id, redis_repl_id, recovery_epoch, recovery_state, updated_at " +
            "FROM sys_runtime_meta WHERE id = 1 FOR UPDATE")
    SysRuntimeMetaEntity selectForUpdate();

    @Update("UPDATE sys_runtime_meta SET runtime_generation = #{newGen}, redis_run_id = #{runId}, " +
            "redis_repl_id = #{replId}, recovery_epoch = #{newEpoch}, recovery_state = 'RECOVERING' " +
            "WHERE id = 1 AND recovery_epoch = #{expectedEpoch}")
    int advanceToRecovering(@Param("newGen") long newGen,
                            @Param("runId") String runId,
                            @Param("replId") String replId,
                            @Param("newEpoch") long newEpoch,
                            @Param("expectedEpoch") long expectedEpoch);

    @Update("UPDATE sys_runtime_meta SET recovery_state = 'OPEN' " +
            "WHERE id = 1 AND runtime_generation = #{gen} AND recovery_epoch = #{epoch} AND recovery_state = 'RECOVERING'")
    int reopenOpen(@Param("gen") long gen, @Param("epoch") long epoch);

    @Select("SELECT ROUND(UNIX_TIMESTAMP(CURRENT_TIMESTAMP(3)) * 1000)")
    Long selectDbNowMs();
}
