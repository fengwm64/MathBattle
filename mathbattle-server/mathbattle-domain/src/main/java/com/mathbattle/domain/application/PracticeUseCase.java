package com.mathbattle.domain.application;

import com.mathbattle.domain.common.DomainException;
import com.mathbattle.domain.common.ErrorCode;
import com.mathbattle.domain.errorbook.RuleBasedWeaknessAdvisor;
import com.mathbattle.domain.port.CatalogRepositoryPort;
import com.mathbattle.domain.port.ErrorbookRepositoryPort;
import com.mathbattle.domain.port.PracticeSessionPort;
import com.mathbattle.domain.question.AnswerJudge;
import com.mathbattle.domain.question.GeneratedQuestion;
import com.mathbattle.domain.question.ModeSpec;
import com.mathbattle.domain.question.QuestionSetAssembler;
import com.mathbattle.domain.user.ClientCapability;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

public final class PracticeUseCase {
    private final CatalogRepositoryPort catalogRepo;
    private final QuestionSetAssembler assembler;
    private final PracticeSessionPort sessionPort;
    private final ErrorbookRepositoryPort errorbookRepo;
    private final SecureRandom secureRandom = new SecureRandom();

    public PracticeUseCase(
            CatalogRepositoryPort catalogRepo,
            QuestionSetAssembler assembler,
            PracticeSessionPort sessionPort,
            ErrorbookRepositoryPort errorbookRepo
    ) {
        this.catalogRepo = catalogRepo;
        this.assembler = assembler;
        this.sessionPort = sessionPort;
        this.errorbookRepo = errorbookRepo;
    }

    public record StartedPractice(String sessionId, ModeSpec mode, List<GeneratedQuestion> questions) {
    }

    public record AnswerSubmission(int questionIndex, String answer, Integer responseTimeMs) {
    }

    public record PracticeAnswerResult(
            int questionIndex,
            boolean correct,
            String reason
    ) {
    }

    public record QuestionCheckDetail(
            int questionIndex,
            boolean correct,
            String submittedAnswer,
            String correctAnswer,
            String reason
    ) {
    }

    public record PracticeCheckResult(
            String sessionId,
            int totalQuestions,
            int correctCount,
            double accuracyPercent,
            List<QuestionCheckDetail> details
    ) {
    }

    public StartedPractice startPractice(long userId, int modeId, int count, Set<ClientCapability> capabilities) {
        if (count < 1 || count > 20) {
            throw new DomainException(ErrorCode.BAD_REQUEST, "练习题数必须在 1~20 之间");
        }
        ModeSpec mode = catalogRepo.findModeById(modeId)
                .filter(ModeSpec::enabled)
                .orElseThrow(() -> new DomainException(ErrorCode.NOT_FOUND, "不支持或未启用的游戏模式: " + modeId));

        Set<ClientCapability> effectiveCaps = (capabilities == null || capabilities.isEmpty())
                ? Set.of(ClientCapability.HANDWRITING_17)
                : capabilities;

        long seed = secureRandom.nextLong();
        List<GeneratedQuestion> questions = assembler.assemble(mode, count, seed, effectiveCaps);

        String sessionId = UUID.randomUUID().toString();
        List<PracticeSessionPort.StoredQuestion> stored = questions.stream()
                .map(q -> new PracticeSessionPort.StoredQuestion(
                        q.questionIndex(),
                        q.modeId(),
                        q.prompt(),
                        q.correctAnswer(),
                        q.answerSpec(),
                        q.pedagogicalFingerprint()
                ))
                .toList();

        sessionPort.save(new PracticeSessionPort.PracticeSession(
                sessionId,
                userId,
                modeId,
                false,
                Instant.now(),
                stored
        ));

        return new StartedPractice(sessionId, mode, questions);
    }

    /**
     * Authoritative per-question judgment during live practice (never leaks correctAnswer).
     */
    public PracticeAnswerResult judgePracticeAnswer(long userId, String sessionId, int questionIndex, String rawAnswer) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new DomainException(ErrorCode.BAD_REQUEST, "sessionId 不能为空");
        }
        PracticeSessionPort.PracticeSession session = sessionPort.find(sessionId.trim(), userId)
                .orElseThrow(() -> new DomainException(ErrorCode.NOT_FOUND, "练习会话不存在、已过期或已提交"));
        PracticeSessionPort.StoredQuestion target = session.questions().stream()
                .filter(q -> q.questionIndex() == questionIndex)
                .findFirst()
                .orElseThrow(() -> new DomainException(ErrorCode.BAD_REQUEST, "题目序号无效: " + questionIndex));

        String trimmed = rawAnswer == null ? "" : rawAnswer.trim();
        AnswerJudge.JudgmentResult judge = AnswerJudge.judge(target.answerSpec(), target.correctAnswer(), trimmed);
        return new PracticeAnswerResult(questionIndex, judge.correct(), judge.reason());
    }

    public PracticeCheckResult checkPractice(long userId, String sessionId, List<AnswerSubmission> answers) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new DomainException(ErrorCode.BAD_REQUEST, "sessionId 不能为空");
        }
        PracticeSessionPort.PracticeSession session = sessionPort.findAndDelete(sessionId.trim(), userId)
                .orElseThrow(() -> new DomainException(ErrorCode.NOT_FOUND, "练习会话不存在、已过期或已提交"));

        Map<Integer, AnswerSubmission> byIndex = (answers == null ? List.<AnswerSubmission>of() : answers)
                .stream()
                .collect(Collectors.toMap(AnswerSubmission::questionIndex, a -> a, (a, b) -> b));

        Instant now = Instant.now();
        List<QuestionCheckDetail> details = new ArrayList<>(session.questions().size());
        int correctCount = 0;

        for (PracticeSessionPort.StoredQuestion q : session.questions()) {
            AnswerSubmission sub = byIndex.get(q.questionIndex());
            String rawAns = sub != null && sub.answer() != null ? sub.answer().trim() : "";
            AnswerJudge.JudgmentResult judge = AnswerJudge.judge(q.answerSpec(), q.correctAnswer(), rawAns);
            if (judge.correct()) {
                correctCount++;
            }
            if (session.errorbookPractice()) {
                String storedAns = clamp64(rawAns.isEmpty() ? "未作答" : rawAns);
                int assumedNextLevel = judge.correct() ? 1 : 0;
                errorbookRepo.recordReviewOutcome(
                        userId,
                        q.pedagogicalFingerprint(),
                        judge.correct(),
                        storedAns,
                        now,
                        RuleBasedWeaknessAdvisor.computeNextReviewAt(assumedNextLevel, judge.correct(), now)
                );
            } else if (!judge.correct()) {
                errorbookRepo.upsertWrongAttempt(
                        userId,
                        q.modeId(),
                        q.pedagogicalFingerprint(),
                        q.prompt(),
                        q.correctAnswer(),
                        clamp64(rawAns.isEmpty() ? "未作答" : rawAns),
                        now
                );
            }

            details.add(new QuestionCheckDetail(
                    q.questionIndex(),
                    judge.correct(),
                    rawAns,
                    q.correctAnswer(),
                    judge.reason()
            ));
        }

        int total = session.questions().size();
        double accuracy = total == 0 ? 0.0 : Math.round((correctCount * 1000.0) / total) / 10.0;
        return new PracticeCheckResult(sessionId, total, correctCount, accuracy, details);
    }

    private static String clamp64(String s) {
        if (s == null) {
            return "";
        }
        if (s.length() <= 64) {
            return s;
        }
        int end = 64;
        if (Character.isHighSurrogate(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(0, end);
    }
}
