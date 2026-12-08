package com.mathbattle.infra.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@Order(0)
public class UtcSessionVerifier implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(UtcSessionVerifier.class);

    private final JdbcTemplate jdbcTemplate;

    public UtcSessionVerifier(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        String sessionTz = jdbcTemplate.queryForObject("SELECT @@session.time_zone", String.class);
        if (!"+00:00".equals(sessionTz) && !"UTC".equalsIgnoreCase(sessionTz)) {
            throw new IllegalStateException("MySQL session time_zone MUST be UTC (+00:00), got: " + sessionTz);
        }
        log.info("Verified MySQL session time_zone = {}", sessionTz);
    }
}
