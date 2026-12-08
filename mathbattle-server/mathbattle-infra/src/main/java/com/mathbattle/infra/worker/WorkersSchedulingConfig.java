package com.mathbattle.infra.worker;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "mathbattle.workers.enabled", havingValue = "true", matchIfMissing = true)
public class WorkersSchedulingConfig {
}
