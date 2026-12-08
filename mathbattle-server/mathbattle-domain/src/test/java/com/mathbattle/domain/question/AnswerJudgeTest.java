package com.mathbattle.domain.question;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnswerJudgeTest {

    @Test
    void integerStripsLeadingZeros() {
        AnswerSpec spec = AnswerSpec.integer(4);
        var res = AnswerJudge.judge(spec, "5", "05");
        assertTrue(res.correct());
        assertEquals("5", res.canonicalAnswer());
    }

    @Test
    void fixedDigitBlankPreservesLeadingZeros() {
        AnswerSpec spec = AnswerSpec.fixedDigitBlank(2);
        assertFalse(AnswerJudge.judge(spec, "05", "5").correct());
        assertTrue(AnswerJudge.judge(spec, "05", "05").correct());
    }

    @Test
    void reducedFractionCheckedBeforeNumericEquivalence() {
        AnswerSpec reduced = AnswerSpec.fraction(true);
        var unreduced = AnswerJudge.judge(reduced, "1/2", "2/4");
        assertFalse(unreduced.correct());
        assertEquals("NOT_REDUCED_FRACTION", unreduced.reason());

        var valid = AnswerJudge.judge(reduced, "1/2", "1/2");
        assertTrue(valid.correct());

        // Raw answers remain distinct for payload-bound idempotency keys
        assertNotEquals(unreduced.rawTrimmedAnswer(), valid.rawTrimmedAnswer());
    }

    @Test
    void decimalNumericEquivalence() {
        AnswerSpec spec = AnswerSpec.decimal(8);
        assertTrue(AnswerJudge.judge(spec, "1.5", "1.50").correct());
        assertFalse(AnswerJudge.judge(spec, "1.5", "1.55").correct());
    }
}
