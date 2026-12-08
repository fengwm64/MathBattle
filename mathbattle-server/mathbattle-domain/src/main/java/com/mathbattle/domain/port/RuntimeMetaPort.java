package com.mathbattle.domain.port;

public interface RuntimeMetaPort {

    enum RecoveryState {
        OPEN,
        RECOVERING
    }

    record RuntimeIncarnation(
            long runtimeGeneration,
            String redisRunId,
            String redisReplId,
            long recoveryEpoch,
            RecoveryState recoveryState
    ) {
    }

    RuntimeIncarnation current();

    default RuntimeIncarnation resync() {
        return current();
    }
}
