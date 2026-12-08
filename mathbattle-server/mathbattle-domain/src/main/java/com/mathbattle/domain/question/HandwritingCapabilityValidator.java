package com.mathbattle.domain.question;

import com.mathbattle.domain.common.DomainException;
import com.mathbattle.domain.common.ErrorCode;
import com.mathbattle.domain.user.ClientCapability;

import java.util.Set;

public final class HandwritingCapabilityValidator {
    private static final String HANDWRITING_17_ANSWER_CHARS = "0123456789></=";

    private HandwritingCapabilityValidator() {
    }

    public static void validate(ModeSpec mode, GeneratedQuestion question, Set<ClientCapability> clientCapabilities) {
        AnswerSpec spec = question.answerSpec();
        if (!mode.allowedFormats().contains(spec.format())) {
            throw new DomainException(ErrorCode.INTERNAL_ERROR,
                    "Mode " + mode.modeId() + " produced disallowed format " + spec.format());
        }

        if (clientCapabilities != null && !clientCapabilities.containsAll(spec.requiredCapabilities())) {
            throw new DomainException(ErrorCode.CAPABILITY_MISMATCH,
                    "Client lacks capabilities " + spec.requiredCapabilities() + " for mode " + mode.modeId());
        }

        String ans = question.correctAnswer();
        if (ans == null || ans.isEmpty()) {
            throw new DomainException(ErrorCode.INTERNAL_ERROR, "Generated empty answer for mode " + mode.modeId());
        }

        if (spec.format() != AnswerFormat.DECIMAL) {
            for (int i = 0; i < ans.length(); i++) {
                if (HANDWRITING_17_ANSWER_CHARS.indexOf(ans.charAt(i)) < 0) {
                    throw new DomainException(ErrorCode.INTERNAL_ERROR,
                            "Answer '" + ans + "' violates HANDWRITING_17 alphabet in mode " + mode.modeId());
                }
            }
        }

        switch (spec.format()) {
            case RELATION -> {
                if (!(">".equals(ans) || "<".equals(ans) || "=".equals(ans))) {
                    throw new DomainException(ErrorCode.INTERNAL_ERROR, "Invalid relation answer: " + ans);
                }
            }
            case INTEGER -> {
                int val = Integer.parseInt(ans);
                if (val < 0 || val > 9999 || ans.length() > 4) {
                    throw new DomainException(ErrorCode.INTERNAL_ERROR,
                            "Handwriting integer answer out of [0,9999]: " + ans + " in mode " + mode.modeId());
                }
            }
            case FIXED_DIGIT_BLANK -> {
                if (ans.length() != spec.fixedWidth() || ans.length() < 1 || ans.length() > 4) {
                    throw new DomainException(ErrorCode.INTERNAL_ERROR,
                            "Fixed blank width mismatch: " + ans + " in mode " + mode.modeId());
                }
            }
            case FRACTION -> {
                if (ans.length() > 5) {
                    throw new DomainException(ErrorCode.INTERNAL_ERROR,
                            "Fraction answer exceeds 5 chars: " + ans + " in mode " + mode.modeId());
                }
                ExactMath.Rational r = ExactMath.Rational.parse(ans);
                if (r.isInteger() || !r.isPositive()) {
                    throw new DomainException(ErrorCode.INTERNAL_ERROR,
                            "Fraction answer must be positive non-integer reduced fraction: " + ans);
                }
            }
            case DECIMAL -> {
                if (ans.length() > spec.maxLength()) {
                    throw new DomainException(ErrorCode.INTERNAL_ERROR, "Decimal exceeds max length: " + ans);
                }
            }
        }

        AnswerJudge.JudgmentResult selfCheck = AnswerJudge.judge(spec, ans, ans);
        if (!selfCheck.correct()) {
            throw new DomainException(ErrorCode.INTERNAL_ERROR,
                    "Self-judge failed for mode " + mode.modeId() + " answer=" + ans + " reason=" + selfCheck.reason());
        }
    }
}
