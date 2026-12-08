package com.mathbattle.domain.question;

import com.mathbattle.domain.user.ClientCapability;

import java.util.Objects;
import java.util.Set;

public record AnswerSpec(
        AnswerFormat format,
        InputHint inputHint,
        int maxLength,
        int fixedWidth,
        boolean requireReduced,
        String allowedChars,
        Set<ClientCapability> requiredCapabilities
) {
    public AnswerSpec {
        Objects.requireNonNull(format, "format");
        Objects.requireNonNull(inputHint, "inputHint");
        Objects.requireNonNull(allowedChars, "allowedChars");
        requiredCapabilities = requiredCapabilities == null ? Set.of() : Set.copyOf(requiredCapabilities);
    }

    public static AnswerSpec relation() {
        return new AnswerSpec(
                AnswerFormat.RELATION,
                InputHint.SINGLE_CHAR,
                1,
                0,
                false,
                "><=",
                Set.of(ClientCapability.HANDWRITING_17)
        );
    }

    public static AnswerSpec integer(int maxDigits) {
        InputHint hint = maxDigits <= 1 ? InputHint.SINGLE_CHAR : InputHint.MULTI_CHAR;
        return new AnswerSpec(
                AnswerFormat.INTEGER,
                hint,
                maxDigits,
                0,
                false,
                "0123456789",
                Set.of(ClientCapability.HANDWRITING_17)
        );
    }

    public static AnswerSpec fraction(boolean requireReduced) {
        return new AnswerSpec(
                AnswerFormat.FRACTION,
                InputHint.MULTI_CHAR,
                5,
                0,
                requireReduced,
                "0123456789/",
                Set.of(ClientCapability.HANDWRITING_17)
        );
    }

    public static AnswerSpec fixedDigitBlank(int fixedWidth) {
        InputHint hint = fixedWidth <= 1 ? InputHint.SINGLE_CHAR : InputHint.MULTI_CHAR;
        return new AnswerSpec(
                AnswerFormat.FIXED_DIGIT_BLANK,
                hint,
                fixedWidth,
                fixedWidth,
                false,
                "0123456789",
                Set.of(ClientCapability.HANDWRITING_17)
        );
    }

    public static AnswerSpec decimal(int maxLength) {
        return new AnswerSpec(
                AnswerFormat.DECIMAL,
                InputHint.KEYPAD_DECIMAL,
                maxLength,
                0,
                false,
                "0123456789.",
                Set.of(ClientCapability.DECIMAL_KEYPAD)
        );
    }
}
