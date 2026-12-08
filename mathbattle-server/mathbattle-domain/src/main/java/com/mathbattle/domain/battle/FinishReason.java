package com.mathbattle.domain.battle;

public enum FinishReason {
    COMPLETED,
    TIME_UP,
    SURRENDER,
    DISCONNECT_TIMEOUT,
    READY_TIMEOUT,
    REDIS_RESET,
    COMMIT_ABORTED
}
