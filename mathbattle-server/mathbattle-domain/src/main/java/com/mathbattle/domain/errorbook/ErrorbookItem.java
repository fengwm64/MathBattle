package com.mathbattle.domain.errorbook;

import java.time.Instant;

public record ErrorbookItem(
        long id,
        long userId,
        int modeId,
        String modeName,
        String pedagogicalFingerprint,
        String questionContent,
        String correctAnswer,
        String lastWrongAnswer,
        int errorCount,
        boolean mastered,
        int masteryLevel,
        Instant nextReviewAt,
        Instant lastReviewedAt,
        Instant lastOccurredAt
) {
}
