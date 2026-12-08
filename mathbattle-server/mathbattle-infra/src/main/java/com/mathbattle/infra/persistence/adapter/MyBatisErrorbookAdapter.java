package com.mathbattle.infra.persistence.adapter;

import com.mathbattle.domain.errorbook.ErrorbookItem;
import com.mathbattle.domain.port.ErrorbookRepositoryPort;
import com.mathbattle.infra.persistence.UtcTime;
import com.mathbattle.infra.persistence.mapper.UserErrorbookMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Repository
public class MyBatisErrorbookAdapter implements ErrorbookRepositoryPort {
    private final UserErrorbookMapper mapper;

    public MyBatisErrorbookAdapter(UserErrorbookMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public PageData<ErrorbookItem> listPage(long userId, Integer modeId, int page, int pageSize) {
        long total = mapper.countWithMode(userId, modeId);
        int offset = (page - 1) * pageSize;
        List<ErrorbookItem> items = mapper.selectPageWithMode(userId, modeId, pageSize, offset)
                .stream()
                .map(this::mapRow)
                .toList();
        int totalPages = total == 0 ? 0 : (int) ((total + pageSize - 1) / pageSize);
        return new PageData<>(items, total, page, pageSize, totalPages);
    }

    @Override
    public StatsData getStats(long userId) {
        List<ModeCount> byMode = mapper.countByModeUnmastered(userId).stream()
                .map(r -> new ModeCount(
                        ((Number) r.get("mode_id")).intValue(),
                        String.valueOf(r.get("mode_name")),
                        ((Number) r.get("cnt")).longValue()
                ))
                .toList();
        long totalUnmastered = byMode.stream().mapToLong(ModeCount::count).sum();
        List<ErrorbookItem> topFrequent = mapper.selectTopFrequent(userId).stream()
                .map(this::mapRow)
                .toList();
        return new StatsData(totalUnmastered, byMode, topFrequent);
    }

    @Override
    public List<ErrorbookItem> listPracticeCandidates(long userId, Integer modeId, int limit) {
        return mapper.selectPracticeCandidates(userId, modeId, limit).stream()
                .map(this::mapRow)
                .toList();
    }

    @Override
    public void upsertWrongAttempt(long userId, int modeId, String fingerprint, String questionContent,
                                   String correctAnswer, String wrongAnswer, Instant occurredAt) {
        mapper.upsertWrongAttempt(
                userId, modeId, fingerprint, questionContent, correctAnswer,
                wrongAnswer, UtcTime.toUtcLocalDateTime(occurredAt)
        );
    }

    @Override
    public void recordReviewOutcome(long userId, String fingerprint, boolean correct, String submittedAnswer,
                                    Instant reviewedAt, Instant nextReviewAt) {
        mapper.recordReviewOutcome(
                userId,
                fingerprint,
                correct,
                submittedAnswer,
                UtcTime.toUtcLocalDateTime(reviewedAt),
                UtcTime.toUtcLocalDateTime(nextReviewAt)
        );
    }

    @Override
    public boolean markMastered(long userId, String fingerprint, Instant reviewedAt) {
        return mapper.markMastered(userId, fingerprint, UtcTime.toUtcLocalDateTime(reviewedAt)) > 0;
    }

    private ErrorbookItem mapRow(Map<String, Object> r) {
        return new ErrorbookItem(
                ((Number) r.get("id")).longValue(),
                ((Number) r.get("user_id")).longValue(),
                ((Number) r.get("mode_id")).intValue(),
                r.get("mode_name") != null ? String.valueOf(r.get("mode_name")) : ("模式" + r.get("mode_id")),
                String.valueOf(r.get("pedagogical_fingerprint")),
                String.valueOf(r.get("question_content")),
                String.valueOf(r.get("correct_answer")),
                String.valueOf(r.get("last_wrong_answer")),
                ((Number) r.get("error_count")).intValue(),
                toBool(r.get("mastered")),
                ((Number) r.get("mastery_level")).intValue(),
                toInstant(r.get("next_review_at")),
                toInstant(r.get("last_reviewed_at")),
                toInstant(r.get("last_occurred_at"))
        );
    }

    private static boolean toBool(Object o) {
        if (o instanceof Boolean b) return b;
        if (o instanceof Number n) return n.intValue() != 0;
        return false;
    }

    private static Instant toInstant(Object o) {
        if (o == null) return null;
        if (o instanceof Timestamp ts) return ts.toInstant();
        if (o instanceof LocalDateTime ldt) return UtcTime.fromUtcLocalDateTime(ldt);
        return null;
    }
}
