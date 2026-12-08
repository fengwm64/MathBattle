package com.mathbattle.infra.kafka;

import com.mathbattle.infra.config.MathBattleProperties;
import com.mathbattle.infra.persistence.UtcTime;
import com.mathbattle.infra.persistence.entity.OutboxEventEntity;
import com.mathbattle.infra.persistence.mapper.OutboxEventMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

@Service
public class OutboxRelayService {
    private static final Logger log = LoggerFactory.getLogger(OutboxRelayService.class);

    private final OutboxEventMapper outboxMapper;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final MathBattleProperties props;
    private final TransactionTemplate txTemplate;

    public OutboxRelayService(
            OutboxEventMapper outboxMapper,
            KafkaTemplate<String, String> kafkaTemplate,
            MathBattleProperties props,
            TransactionTemplate txTemplate
    ) {
        this.outboxMapper = outboxMapper;
        this.kafkaTemplate = kafkaTemplate;
        this.props = props;
        this.txTemplate = txTemplate;
    }

    public int publishBatchOnce() {
        String topic = (props.kafka() != null && props.kafka().battleConfirmedTopic() != null)
                ? props.kafka().battleConfirmedTopic()
                : "mathbattle.battle.confirmed";

        Integer count = txTemplate.execute(status -> {
            List<OutboxEventEntity> pending = outboxMapper.selectPendingForUpdateSkipLocked(50);
            if (pending.isEmpty()) {
                return 0;
            }
            List<CompletableFuture<SendResult<String, String>>> futures = new ArrayList<>(pending.size());
            for (OutboxEventEntity ev : pending) {
                futures.add(kafkaTemplate.send(topic, ev.getAggregateId(), ev.getPayloadJson()));
            }
            int published = 0;
            for (int i = 0; i < pending.size(); i++) {
                OutboxEventEntity ev = pending.get(i);
                try {
                    futures.get(i).get(5, TimeUnit.SECONDS);
                    outboxMapper.markPublished(ev.getId());
                    published++;
                } catch (Exception e) {
                    int retry = (ev.getRetryCount() != null ? ev.getRetryCount() : 0) + 1;
                    long delaySec = Math.min(60L, 1L << Math.min(6, retry));
                    outboxMapper.markRetry(ev.getId(), UtcTime.toUtcLocalDateTime(Instant.now().plusSeconds(delaySec)));
                    log.warn("Outbox publish failed for eventId={}, scheduled retry #{} in {}s",
                            ev.getEventId(), retry, delaySec, e);
                }
            }
            return published;
        });
        return count != null ? count : 0;
    }
}
