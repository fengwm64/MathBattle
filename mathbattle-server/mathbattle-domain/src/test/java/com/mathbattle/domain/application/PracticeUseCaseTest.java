package com.mathbattle.domain.application;

import com.mathbattle.domain.errorbook.ErrorbookItem;
import com.mathbattle.domain.port.CatalogRepositoryPort;
import com.mathbattle.domain.port.ErrorbookRepositoryPort;
import com.mathbattle.domain.port.PracticeSessionPort;
import com.mathbattle.domain.question.AnswerFormat;
import com.mathbattle.domain.question.AnswerJudge;
import com.mathbattle.domain.question.ModeSpec;
import com.mathbattle.domain.question.PlaylistSpec;
import com.mathbattle.domain.question.QuestionRecipeRegistry;
import com.mathbattle.domain.question.QuestionSetAssembler;
import com.mathbattle.domain.question.RankTierSpec;
import com.mathbattle.domain.user.ClientCapability;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PracticeUseCaseTest {

    @Test
    void judgePracticeAnswerAllowsRetryAndPreservesSessionUntilFinalCheck() {
        ModeSpec mode = new ModeSpec(
                1,
                "10以内比大小",
                "",
                1,
                Set.of(AnswerFormat.RELATION),
                Set.of(ClientCapability.HANDWRITING_17),
                "COMPARISON",
                Map.of("variant", "INT", "maxVal", 10),
                250,
                2,
                true
        );

        CatalogRepositoryPort catalog = new CatalogRepositoryPort() {
            @Override
            public List<RankTierSpec> getTiersWithModes() {
                return List.of();
            }

            @Override
            public Optional<ModeSpec> findModeById(int modeId) {
                return modeId == 1 ? Optional.of(mode) : Optional.empty();
            }

            @Override
            public List<ModeSpec> getAllModes() {
                return List.of(mode);
            }

            @Override
            public List<PlaylistSpec> getPlaylists() {
                return List.of();
            }

            @Override
            public Optional<PlaylistSpec> findPlaylistById(int playlistId) {
                return Optional.empty();
            }
        };

        Map<String, PracticeSessionPort.PracticeSession> store = new ConcurrentHashMap<>();
        PracticeSessionPort sessionPort = new PracticeSessionPort() {
            @Override
            public void save(PracticeSession session) {
                store.put(session.sessionId(), session);
            }

            @Override
            public Optional<PracticeSession> find(String sessionId, long userId) {
                PracticeSession s = store.get(sessionId);
                return s != null && s.userId() == userId ? Optional.of(s) : Optional.empty();
            }

            @Override
            public Optional<PracticeSession> findAndDelete(String sessionId, long userId) {
                PracticeSession s = store.get(sessionId);
                if (s == null || s.userId() != userId) {
                    return Optional.empty();
                }
                return Optional.ofNullable(store.remove(sessionId));
            }
        };

        List<String> wrongFingerprints = new ArrayList<>();
        ErrorbookRepositoryPort errorbook = new ErrorbookRepositoryPort() {
            @Override
            public PageData<ErrorbookItem> listPage(long userId, Integer modeId, int page, int pageSize) {
                return new PageData<>(List.of(), 0, page, pageSize, 0);
            }

            @Override
            public StatsData getStats(long userId) {
                return new StatsData(0, List.of(), List.of());
            }

            @Override
            public List<ErrorbookItem> listPracticeCandidates(long userId, Integer modeId, int limit) {
                return List.of();
            }

            @Override
            public void upsertWrongAttempt(long userId, int modeId, String fingerprint, String questionContent,
                                           String correctAnswer, String wrongAnswer, Instant occurredAt) {
                wrongFingerprints.add(fingerprint);
            }

            @Override
            public void recordReviewOutcome(long userId, String fingerprint, boolean correct, String submittedAnswer,
                                            Instant reviewedAt, Instant nextReviewAt) {
            }

            @Override
            public boolean markMastered(long userId, String fingerprint, Instant reviewedAt) {
                return false;
            }
        };

        PracticeUseCase useCase = new PracticeUseCase(
                catalog,
                new QuestionSetAssembler(new QuestionRecipeRegistry()),
                sessionPort,
                errorbook
        );

        PracticeUseCase.StartedPractice started = useCase.startPractice(42L, 1, 2, Set.of(ClientCapability.HANDWRITING_17));
        assertEquals(2, started.questions().size());

        var q1 = started.questions().get(0);
        var q2 = started.questions().get(1);
        String q1Right = q1.correctAnswer();
        String q2Right = q2.correctAnswer();
        String q2Wrong = ">".equals(q2Right) ? "<" : ">";

        // Wrong attempt returns correct=false without deleting the session
        PracticeUseCase.PracticeAnswerResult wrongRes = useCase.judgePracticeAnswer(42L, started.sessionId(), q2.questionIndex(), q2Wrong);
        assertFalse(wrongRes.correct());
        assertTrue(sessionPort.find(started.sessionId(), 42L).isPresent());

        // Retrying the same question with the right answer returns correct=true
        PracticeUseCase.PracticeAnswerResult retryRight = useCase.judgePracticeAnswer(42L, started.sessionId(), q2.questionIndex(), q2Right);
        assertTrue(retryRight.correct());
        assertTrue(AnswerJudge.judge(q2.answerSpec(), q2Right, q2Right).correct());

        // Final check consumes session and records Q2 (first-attempt wrong) in errorbook
        PracticeUseCase.PracticeCheckResult checkResult = useCase.checkPractice(42L, started.sessionId(), List.of(
                new PracticeUseCase.AnswerSubmission(q1.questionIndex(), q1Right, 400),
                new PracticeUseCase.AnswerSubmission(q2.questionIndex(), q2Wrong, 600)
        ));
        assertEquals(2, checkResult.totalQuestions());
        assertEquals(1, checkResult.correctCount());
        assertEquals(List.of(q2.pedagogicalFingerprint()), wrongFingerprints);
        assertTrue(sessionPort.find(started.sessionId(), 42L).isEmpty());
    }
}
