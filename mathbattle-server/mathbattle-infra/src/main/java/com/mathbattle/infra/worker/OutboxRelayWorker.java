package com.mathbattle.infra.worker;

import com.mathbattle.infra.kafka.OutboxRelayService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "mathbattle.workers.enabled", havingValue = "true", matchIfMissing = true)
public class OutboxRelayWorker {
    private static final Logger log = LoggerFactory.getLogger(OutboxRelayWorker.class);

    private final OutboxRelayService relayService;

    public OutboxRelayWorker(OutboxRelayService relayService) {
        this.relayService = relayService;
    }

    @Scheduled(fixedDelay = 250L)
    public void relayPendingEvents() {
        try {
            relayService.publishBatchOnce();
        } catch (Exception e) {
            log.warn("Outbox relay poll failed", e);
        }
    }
}
