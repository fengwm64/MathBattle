package com.mathbattle.domain.question;

import java.util.Objects;

public record GeneratedQuestion(
        int questionIndex,
        int modeId,
        String prompt,
        String correctAnswer,
        AnswerSpec answerSpec,
        String pedagogicalFingerprint,
        double difficultyScore,
        String skillTag
) {
    public GeneratedQuestion {
        Objects.requireNonNull(prompt, "prompt");
        Objects.requireNonNull(correctAnswer, "correctAnswer");
        Objects.requireNonNull(answerSpec, "answerSpec");
        Objects.requireNonNull(pedagogicalFingerprint, "pedagogicalFingerprint");
        Objects.requireNonNull(skillTag, "skillTag");
    }
}
