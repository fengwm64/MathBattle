package com.mathbattle.infra.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mathbattle.infra.persistence.entity.OutboxEventEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface OutboxEventMapper extends BaseMapper<OutboxEventEntity> {

    @Select("""
            SELECT id, event_id, event_type, aggregate_id, payload_json, status, retry_count, next_retry_at, created_at, updated_at
            FROM outbox_event
            WHERE status = 'PENDING' AND (next_retry_at IS NULL OR next_retry_at <= CURRENT_TIMESTAMP(3))
            ORDER BY id ASC
            LIMIT #{limit}
            FOR UPDATE SKIP LOCKED
            """)
    List<OutboxEventEntity> selectPendingForUpdateSkipLocked(@Param("limit") int limit);

    @Update("UPDATE outbox_event SET status = 'PUBLISHED' WHERE id = #{id}")
    int markPublished(@Param("id") long id);

    @Update("UPDATE outbox_event SET retry_count = retry_count + 1, next_retry_at = #{nextRetryAt} WHERE id = #{id}")
    int markRetry(@Param("id") long id, @Param("nextRetryAt") LocalDateTime nextRetryAt);
}
