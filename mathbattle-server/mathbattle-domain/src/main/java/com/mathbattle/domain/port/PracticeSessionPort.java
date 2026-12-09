package com.mathbattle.domain.port;

import com.mathbattle.domain.question.AnswerSpec;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface PracticeSessionPort {

    record StoredQuestion(
            int questionIndex,
            int modeId,
            String prompt,
            String correctAnswer,
            AnswerSpec answerSpec,
            String pedagogicalFingerprint
    ) {
    }

    record PracticeSession(
            String sessionId,
            long userId,
            Integer modeId,
            boolean errorbookPractice,
            Instant createdAt,
            List<StoredQuestion> questions
    ) {
    }

    void save(PracticeSession session);

    Optional<PracticeSession> find(String sessionId, long userId);

    Optional<PracticeSession> findAndDelete(String sessionId, long userId);
}
