package com.mathbattle.domain.port;

import com.mathbattle.domain.errorbook.ErrorbookItem;

import java.time.Instant;
import java.util.List;

public interface ErrorbookRepositoryPort {

    record PageData<T>(List<T> items, long total, int page, int pageSize, int totalPages) {
    }

    record ModeCount(int modeId, String modeName, long count) {
    }

    record StatsData(long totalErrors, List<ModeCount> byMode, List<ErrorbookItem> topFrequent) {
    }

    PageData<ErrorbookItem> listPage(long userId, Integer modeId, int page, int pageSize);

    StatsData getStats(long userId);

    List<ErrorbookItem> listPracticeCandidates(long userId, Integer modeId, int limit);

    void upsertWrongAttempt(long userId, int modeId, String fingerprint, String questionContent,
                            String correctAnswer, String wrongAnswer, Instant occurredAt);

    void recordReviewOutcome(long userId, String fingerprint, boolean correct, String submittedAnswer,
                             Instant reviewedAt, Instant nextReviewAt);

    boolean markMastered(long userId, String fingerprint, Instant reviewedAt);
}
