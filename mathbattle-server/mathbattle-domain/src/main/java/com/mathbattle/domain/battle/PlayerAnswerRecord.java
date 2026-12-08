package com.mathbattle.domain.battle;

public record PlayerAnswerRecord(
        int questionIndex,
        int modeId,
        String pedagogicalFingerprint,
        String questionContent,
        String correctAnswer,
        String lastUserAnswer,
        boolean correct,
        int attemptCount,
        int errorCount,
        int responseTimeMs,
        long answeredAtMs
) {
}
