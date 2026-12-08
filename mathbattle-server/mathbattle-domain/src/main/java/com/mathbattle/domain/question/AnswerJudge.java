package com.mathbattle.domain.question;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.regex.Pattern;

public final class AnswerJudge {
    private static final Pattern INTEGER_PATTERN = Pattern.compile("^[0-9]{1,8}$");
    private static final Pattern FRACTION_PATTERN = Pattern.compile("^([0-9]{1,6})/([1-9][0-9]{0,5})$");
    private static final Pattern DECIMAL_PATTERN = Pattern.compile("^[0-9]{1,8}(\\.[0-9]{1,6})?$");

    private AnswerJudge() {
    }

    public record JudgmentResult(
            boolean correct,
            String canonicalAnswer,
            String rawTrimmedAnswer,
            String reason
    ) {
    }

    public static JudgmentResult judge(AnswerSpec spec, String expectedCorrectAnswer, String submittedAnswer) {
        if (submittedAnswer == null) {
            return new JudgmentResult(false, "", "", "EMPTY_ANSWER");
        }
        String raw = submittedAnswer.trim();
        if (raw.isEmpty()) {
            return new JudgmentResult(false, "", "", "EMPTY_ANSWER");
        }

        return switch (spec.format()) {
            case RELATION -> judgeRelation(expectedCorrectAnswer, raw);
            case INTEGER -> judgeInteger(spec, expectedCorrectAnswer, raw);
            case FRACTION -> judgeFraction(spec, expectedCorrectAnswer, raw);
            case FIXED_DIGIT_BLANK -> judgeFixedBlank(spec, expectedCorrectAnswer, raw);
            case DECIMAL -> judgeDecimal(spec, expectedCorrectAnswer, raw);
        };
    }

    private static JudgmentResult judgeRelation(String expected, String raw) {
        if (!(">".equals(raw) || "<".equals(raw) || "=".equals(raw))) {
            return new JudgmentResult(false, "", raw, "INVALID_RELATION_SYMBOL");
        }
        boolean ok = expected.trim().equals(raw);
        return new JudgmentResult(ok, raw, raw, ok ? "OK" : "WRONG_VALUE");
    }

    private static JudgmentResult judgeInteger(AnswerSpec spec, String expected, String raw) {
        if (!INTEGER_PATTERN.matcher(raw).matches()) {
            return new JudgmentResult(false, "", raw, "INVALID_INTEGER_FORMAT");
        }
        BigInteger submittedVal = new BigInteger(raw);
        String canonical = submittedVal.toString();
        if (canonical.length() > spec.maxLength()) {
            return new JudgmentResult(false, canonical, raw, "EXCEEDS_MAX_LENGTH");
        }
        BigInteger expectedVal = new BigInteger(expected.trim());
        boolean ok = submittedVal.equals(expectedVal);
        return new JudgmentResult(ok, canonical, raw, ok ? "OK" : "WRONG_VALUE");
    }

    private static JudgmentResult judgeFraction(AnswerSpec spec, String expected, String raw) {
        var matcher = FRACTION_PATTERN.matcher(raw);
        if (!matcher.matches()) {
            return new JudgmentResult(false, "", raw, "INVALID_FRACTION_FORMAT");
        }
        BigInteger num = new BigInteger(matcher.group(1));
        BigInteger den = new BigInteger(matcher.group(2));
        if (raw.length() > Math.max(spec.maxLength() + 2, 8)) {
            return new JudgmentResult(false, "", raw, "EXCEEDS_MAX_LENGTH");
        }
        if (spec.requireReduced()) {
            if (!num.gcd(den).equals(BigInteger.ONE) || den.equals(BigInteger.ONE)) {
                return new JudgmentResult(false, num + "/" + den, raw, "NOT_REDUCED_FRACTION");
            }
        }
        ExactMath.Rational submitted = ExactMath.Rational.of(num, den);
        ExactMath.Rational expectedRational = ExactMath.Rational.parse(expected);
        boolean ok = submitted.equals(expectedRational);
        return new JudgmentResult(ok, submitted.toDisplayString(), raw, ok ? "OK" : "WRONG_VALUE");
    }

    private static JudgmentResult judgeFixedBlank(AnswerSpec spec, String expected, String raw) {
        if (!INTEGER_PATTERN.matcher(raw).matches()) {
            return new JudgmentResult(false, "", raw, "INVALID_BLANK_DIGITS");
        }
        if (raw.length() != spec.fixedWidth()) {
            return new JudgmentResult(false, raw, raw, "INVALID_BLANK_WIDTH");
        }
        boolean ok = expected.trim().equals(raw);
        return new JudgmentResult(ok, raw, raw, ok ? "OK" : "WRONG_VALUE");
    }

    private static JudgmentResult judgeDecimal(AnswerSpec spec, String expected, String raw) {
        if (!DECIMAL_PATTERN.matcher(raw).matches() || raw.length() > spec.maxLength()) {
            return new JudgmentResult(false, "", raw, "INVALID_DECIMAL_FORMAT");
        }
        BigDecimal submittedVal = new BigDecimal(raw);
        BigDecimal expectedVal = new BigDecimal(expected.trim());
        String canonical = ExactMath.formatDecimal(submittedVal);
        boolean ok = submittedVal.compareTo(expectedVal) == 0;
        return new JudgmentResult(ok, canonical, raw, ok ? "OK" : "WRONG_VALUE");
    }
}
