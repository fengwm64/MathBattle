-- MathBattle v3.12 Initial Schema (MySQL 8.0 UTC + Flyway)
-- 11 invariant-driven tables, BIGINT AUTO_INCREMENT PKs, ZERO destructive FK cascades.

CREATE TABLE sys_runtime_meta (
    id                 TINYINT UNSIGNED NOT NULL,
    runtime_generation BIGINT UNSIGNED  NOT NULL,
    redis_run_id       VARCHAR(64)      NOT NULL DEFAULT '',
    redis_repl_id      VARCHAR(64)      NOT NULL DEFAULT '',
    recovery_epoch     BIGINT UNSIGNED  NOT NULL DEFAULT 0,
    recovery_state     VARCHAR(16)      NOT NULL DEFAULT 'RECOVERING',
    updated_at         DATETIME(3)      NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT INTO sys_runtime_meta (id, runtime_generation, redis_run_id, redis_repl_id, recovery_epoch, recovery_state)
VALUES (1, 1, '', '', 0, 'RECOVERING');

CREATE TABLE sys_user (
    id               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    wechat_openid    VARCHAR(128)    NOT NULL,
    username         VARCHAR(50)     NOT NULL,
    avatar_key       VARCHAR(255)    NOT NULL DEFAULT '',
    current_tier_id  TINYINT UNSIGNED NOT NULL DEFAULT 1,
    rating           DECIMAL(10,4)   NOT NULL DEFAULT 1500.0000,
    rating_rd        DECIMAL(10,4)   NOT NULL DEFAULT 350.0000,
    rating_vol       DECIMAL(10,6)   NOT NULL DEFAULT 0.060000,
    last_ranked_at   DATETIME(3)     NULL,
    rating_revision  BIGINT UNSIGNED NOT NULL DEFAULT 0,
    total_games      INT UNSIGNED    NOT NULL DEFAULT 0,
    win_games        INT UNSIGNED    NOT NULL DEFAULT 0,
    exp              BIGINT UNSIGNED NOT NULL DEFAULT 0,
    coins            BIGINT UNSIGNED NOT NULL DEFAULT 0,
    bot_reward_date  DATE            NULL,
    bot_reward_count INT UNSIGNED    NOT NULL DEFAULT 0,
    credit_score     INT             NOT NULL DEFAULT 100,
    status           TINYINT         NOT NULL DEFAULT 0,
    last_active_at   DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_at       DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at       DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    version          INT UNSIGNED    NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_wechat_openid (wechat_openid),
    KEY idx_rating_rev (rating DESC, rating_revision DESC)
) ENGINE=InnoDB AUTO_INCREMENT=10001 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE rank_tier (
    id          TINYINT UNSIGNED NOT NULL,
    tier_code   VARCHAR(32)      NOT NULL,
    tier_name   VARCHAR(32)      NOT NULL,
    min_rating  DECIMAL(10,2)    NOT NULL DEFAULT 0.00,
    sort_order  TINYINT UNSIGNED NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_tier_code (tier_code),
    UNIQUE KEY uk_tier_name (tier_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE game_mode (
    id                         SMALLINT UNSIGNED NOT NULL,
    mode_name                  VARCHAR(64)       NOT NULL,
    description                VARCHAR(255)      NOT NULL,
    difficulty                 TINYINT UNSIGNED  NOT NULL,
    allowed_formats_json       JSON              NOT NULL,
    required_capabilities_json JSON              NOT NULL,
    recipe_code                VARCHAR(48)       NOT NULL,
    recipe_params_json         JSON              NOT NULL,
    min_human_ms               INT UNSIGNED      NOT NULL DEFAULT 300,
    question_count             TINYINT UNSIGNED  NOT NULL DEFAULT 5,
    enabled                    TINYINT(1)        NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    UNIQUE KEY uk_mode_name (mode_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE rank_tier_mode (
    tier_id TINYINT UNSIGNED  NOT NULL,
    mode_id SMALLINT UNSIGNED NOT NULL,
    PRIMARY KEY (tier_id, mode_id),
    KEY idx_mode_id (mode_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE ranked_playlist (
    id                         SMALLINT UNSIGNED NOT NULL,
    playlist_code              VARCHAR(32)       NOT NULL,
    playlist_name              VARCHAR(64)       NOT NULL,
    description                VARCHAR(255)      NOT NULL,
    required_capabilities_json JSON              NOT NULL,
    question_count             TINYINT UNSIGNED  NOT NULL DEFAULT 5,
    sort_order                 TINYINT UNSIGNED  NOT NULL,
    enabled                    TINYINT(1)        NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    UNIQUE KEY uk_playlist_code (playlist_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE ranked_playlist_mode (
    playlist_id SMALLINT UNSIGNED NOT NULL,
    mode_id     SMALLINT UNSIGNED NOT NULL,
    PRIMARY KEY (playlist_id, mode_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE battle_record (
    id                     BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    attempt_id             CHAR(36)         NOT NULL,
    is_rated               TINYINT(1)       NOT NULL DEFAULT 1,
    runtime_generation     BIGINT UNSIGNED  NOT NULL,
    playlist_id            SMALLINT UNSIGNED NULL,
    mode_id                SMALLINT UNSIGNED NULL,
    battle_type            VARCHAR(24)      NOT NULL,
    status                 VARCHAR(24)      NOT NULL,
    finish_reason          VARCHAR(32)      NULL,
    confirmed_at_ms        BIGINT           NULL,
    player1_id             BIGINT UNSIGNED  NOT NULL,
    player2_id             BIGINT UNSIGNED  NOT NULL,
    player1_ticket_id      VARCHAR(64)      NULL,
    player2_ticket_id      VARCHAR(64)      NULL,
    player1_score          INT UNSIGNED     NOT NULL DEFAULT 0,
    player2_score          INT UNSIGNED     NOT NULL DEFAULT 0,
    player1_time_ms        INT UNSIGNED     NOT NULL DEFAULT 0,
    player2_time_ms        INT UNSIGNED     NOT NULL DEFAULT 0,
    winner_id              BIGINT UNSIGNED  NULL,
    p1_rating_delta        DECIMAL(10,4)    NOT NULL DEFAULT 0.0000,
    p2_rating_delta        DECIMAL(10,4)    NOT NULL DEFAULT 0.0000,
    question_snapshot_json JSON             NOT NULL,
    started_at             DATETIME(3)      NULL,
    finished_at            DATETIME(3)      NULL,
    created_at             DATETIME(3)      NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at             DATETIME(3)      NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    version                INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_attempt_id (attempt_id),
    KEY idx_p1_ticket (player1_id, player1_ticket_id),
    KEY idx_p2_ticket (player2_id, player2_ticket_id),
    KEY idx_p1_confirmed (player1_id, confirmed_at_ms),
    KEY idx_p2_confirmed (player2_id, confirmed_at_ms),
    KEY idx_status_gen (status, runtime_generation)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE battle_answer_detail (
    id                      BIGINT UNSIGNED   NOT NULL AUTO_INCREMENT,
    battle_id               BIGINT UNSIGNED   NOT NULL,
    user_id                 BIGINT UNSIGNED   NOT NULL,
    question_index          SMALLINT UNSIGNED NOT NULL,
    mode_id                 SMALLINT UNSIGNED NOT NULL,
    pedagogical_fingerprint VARCHAR(64)       NOT NULL,
    question_content        VARCHAR(255)      NOT NULL,
    correct_answer          VARCHAR(64)       NOT NULL,
    last_user_answer        VARCHAR(64)       NOT NULL DEFAULT '',
    is_correct              TINYINT(1)        NOT NULL DEFAULT 0,
    attempt_count           TINYINT UNSIGNED  NOT NULL DEFAULT 1,
    error_count             TINYINT UNSIGNED  NOT NULL DEFAULT 0,
    response_time_ms        INT UNSIGNED      NOT NULL DEFAULT 0,
    answered_at             DATETIME(3)       NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_battle_user_q (battle_id, user_id, question_index),
    KEY idx_user_answered (user_id, answered_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE user_errorbook (
    id                      BIGINT UNSIGNED   NOT NULL AUTO_INCREMENT,
    user_id                 BIGINT UNSIGNED   NOT NULL,
    mode_id                 SMALLINT UNSIGNED NOT NULL,
    pedagogical_fingerprint VARCHAR(64)       NOT NULL,
    question_content        VARCHAR(255)      NOT NULL,
    correct_answer          VARCHAR(64)       NOT NULL,
    last_wrong_answer       VARCHAR(64)       NOT NULL,
    error_count             INT UNSIGNED      NOT NULL DEFAULT 1,
    mastered                TINYINT(1)        NOT NULL DEFAULT 0,
    mastery_level           TINYINT UNSIGNED  NOT NULL DEFAULT 0,
    next_review_at          DATETIME(3)       NULL,
    last_reviewed_at        DATETIME(3)       NULL,
    last_occurred_at        DATETIME(3)       NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_at              DATETIME(3)       NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at              DATETIME(3)       NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_fp (user_id, pedagogical_fingerprint),
    KEY idx_user_review (user_id, mastered, next_review_at),
    KEY idx_user_mode_time (user_id, mastered, mode_id, last_occurred_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE outbox_event (
    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    event_id      CHAR(36)        NOT NULL,
    event_type    VARCHAR(64)     NOT NULL,
    aggregate_id  VARCHAR(64)     NOT NULL,
    payload_json  JSON            NOT NULL,
    status        VARCHAR(16)     NOT NULL DEFAULT 'PENDING',
    retry_count   INT UNSIGNED    NOT NULL DEFAULT 0,
    next_retry_at DATETIME(3)     NULL,
    created_at    DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at    DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_event_id (event_id),
    KEY idx_status_retry (status, next_retry_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE anti_cheat_log (
    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    battle_id     BIGINT UNSIGNED NOT NULL,
    user_id       BIGINT UNSIGNED NOT NULL,
    rule_code     VARCHAR(48)     NOT NULL,
    severity      VARCHAR(16)     NOT NULL,
    evidence_json JSON            NOT NULL,
    review_status VARCHAR(16)     NOT NULL DEFAULT 'OPEN',
    created_at    DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_battle_user_rule (battle_id, user_id, rule_code),
    KEY idx_user_created (user_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
