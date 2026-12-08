package com.mathbattle.domain.application;

import com.mathbattle.domain.common.DomainException;
import com.mathbattle.domain.common.ErrorCode;
import com.mathbattle.domain.errorbook.ErrorbookItem;
import com.mathbattle.domain.errorbook.PracticePrescription;
import com.mathbattle.domain.errorbook.WeaknessAdvisorPort;
import com.mathbattle.domain.port.CatalogRepositoryPort;
import com.mathbattle.domain.port.ErrorbookRepositoryPort;
import com.mathbattle.domain.port.PracticeSessionPort;
import com.mathbattle.domain.question.AnswerFormat;
import com.mathbattle.domain.question.AnswerSpec;
import com.mathbattle.domain.question.ModeSpec;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class ErrorbookUseCase {
    private final ErrorbookRepositoryPort errorbookRepo;
    private final CatalogRepositoryPort catalogRepo;
    private final PracticeSessionPort sessionPort;
    private final WeaknessAdvisorPort weaknessAdvisor;

    public ErrorbookUseCase(
            ErrorbookRepositoryPort errorbookRepo,
            CatalogRepositoryPort catalogRepo,
            PracticeSessionPort sessionPort,
            WeaknessAdvisorPort weaknessAdvisor
    ) {
        this.errorbookRepo = errorbookRepo;
        this.catalogRepo = catalogRepo;
        this.sessionPort = sessionPort;
        this.weaknessAdvisor = weaknessAdvisor;
    }

    public record ErrorbookPracticeQuestion(
            int questionIndex,
            int modeId,
            String modeName,
            String prompt,
            AnswerSpec answerSpec,
            String pedagogicalFingerprint
    ) {
    }

    public record StartedErrorbookPractice(
            String sessionId,
            Integer modeId,
            PracticePrescription prescription,
            List<ErrorbookPracticeQuestion> questions
    ) {
    }

    public ErrorbookRepositoryPort.PageData<ErrorbookItem> list(long userId, Integer modeId, int page, int pageSize) {
        return errorbookRepo.listPage(userId, modeId, Math.max(1, page), Math.min(50, Math.max(1, pageSize)));
    }

    public ErrorbookRepositoryPort.StatsData stats(long userId) {
        return errorbookRepo.getStats(userId);
    }

    public boolean markMastered(long userId, String fingerprint) {
        if (fingerprint == null || fingerprint.isBlank()) {
            throw new DomainException(ErrorCode.BAD_REQUEST, "题目指纹不能为空");
        }
        return errorbookRepo.markMastered(userId, fingerprint.trim(), Instant.now());
    }

    public StartedErrorbookPractice startErrorPractice(long userId, Integer modeId, int count) {
        int safeCount = Math.min(20, Math.max(1, count));
        List<ErrorbookItem> candidates = errorbookRepo.listPracticeCandidates(userId, modeId, safeCount);
        if (candidates.isEmpty()) {
            throw new DomainException(ErrorCode.NOT_FOUND, "暂无待巩固的错题记录，请先进行对战或练习");
        }

        PracticePrescription prescription = weaknessAdvisor.prescribe(userId, modeId, candidates);

        String sessionId = UUID.randomUUID().toString();
        List<PracticeSessionPort.StoredQuestion> stored = new ArrayList<>(candidates.size());
        List<ErrorbookPracticeQuestion> clientQuestions = new ArrayList<>(candidates.size());

        for (int i = 0; i < candidates.size(); i++) {
            ErrorbookItem item = candidates.get(i);
            int qIndex = i + 1;
            AnswerSpec spec = inferAnswerSpec(item.modeId(), item.correctAnswer());
            stored.add(new PracticeSessionPort.StoredQuestion(
                    qIndex,
                    item.modeId(),
                    item.questionContent(),
                    item.correctAnswer(),
                    spec,
                    item.pedagogicalFingerprint()
            ));
            clientQuestions.add(new ErrorbookPracticeQuestion(
                    qIndex,
                    item.modeId(),
                    item.modeName(),
                    item.questionContent(),
                    spec,
                    item.pedagogicalFingerprint()
            ));
        }

        sessionPort.save(new PracticeSessionPort.PracticeSession(
                sessionId,
                userId,
                modeId,
                true,
                Instant.now(),
                stored
        ));

        return new StartedErrorbookPractice(sessionId, modeId, prescription, clientQuestions);
    }

    private AnswerSpec inferAnswerSpec(int modeId, String correctAnswer) {
        String ans = correctAnswer.trim();
        if (">".equals(ans) || "<".equals(ans) || "=".equals(ans)) {
            return AnswerSpec.relation();
        }
        if (ans.contains("/")) {
            ModeSpec mode = catalogRepo.findModeById(modeId).orElse(null);
            boolean requireReduced = mode == null || mode.allowedFormats().contains(AnswerFormat.FRACTION);
            return AnswerSpec.fraction(requireReduced);
        }
        if (ans.contains(".")) {
            return AnswerSpec.decimal(Math.max(4, ans.length()));
        }
        if (ans.length() > 1 && ans.startsWith("0")) {
            return AnswerSpec.fixedDigitBlank(ans.length());
        }
        return AnswerSpec.integer(Math.min(4, Math.max(1, ans.length())));
    }
}
