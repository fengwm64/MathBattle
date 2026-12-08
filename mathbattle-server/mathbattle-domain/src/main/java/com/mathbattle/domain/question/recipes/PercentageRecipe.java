package com.mathbattle.domain.question.recipes;

import com.mathbattle.domain.question.AnswerSpec;
import com.mathbattle.domain.question.ModeSpec;
import com.mathbattle.domain.question.QuestionRecipe;
import com.mathbattle.domain.user.ClientCapability;

import java.util.Random;
import java.util.Set;

/**
 * Mode 32: Exact percentage calculation across 4 subtypes.
 * Fixes legacy ZeroDivisionError (when number == 0 and percentage < 100) and float truncation.
 */
public final class PercentageRecipe implements QuestionRecipe {

    // {percentage, reducedNumerator, reducedDenominator} where p/100 = reducedNumerator/reducedDenominator
    private static final int[][] EXACT_PCT_STEPS = {
            {10, 1, 10},
            {20, 1, 5},
            {25, 1, 4},
            {40, 2, 5},
            {50, 1, 2},
            {60, 3, 5},
            {75, 3, 4},
            {80, 4, 5},
            {100, 1, 1}
    };

    // {decimalString, percentInteger}
    private static final String[][] EXACT_DEC_TO_PCT = {
            {"0.1", "10"}, {"0.2", "20"}, {"0.25", "25"}, {"0.3", "30"},
            {"0.4", "40"}, {"0.5", "50"}, {"0.6", "60"}, {"0.7", "70"},
            {"0.75", "75"}, {"0.8", "80"}, {"0.9", "90"}, {"1.0", "100"},
            {"1.25", "125"}, {"1.5", "150"}, {"1.75", "175"}, {"2.5", "250"}
    };

    @Override
    public DraftQuestion generate(ModeSpec mode, Random rng, int slotIndex, int totalSlots, Set<ClientCapability> caps) {
        int type = RecipeHelper.nextIntInclusive(rng, 1, 4);
        int[] pctRow = EXACT_PCT_STEPS[rng.nextInt(EXACT_PCT_STEPS.length)];
        int pct = pctRow[0];
        int num = pctRow[1];
        int denom = pctRow[2];

        return switch (type) {
            case 1 -> {
                // number * pct% = ans  => number = k * denom, ans = k * num
                int maxK = Math.max(1, 999 / Math.max(1, denom));
                int k = RecipeHelper.nextIntInclusive(rng, 1, Math.min(40, maxK));
                int number = k * denom;
                int ans = k * num;
                yield new DraftQuestion(
                        number + " × " + pct + "% = {BANK}",
                        String.valueOf(ans),
                        AnswerSpec.integer(4),
                        "PCT_T1:" + number + "*" + pct,
                        6.5,
                        "PERCENTAGE_MUL"
                );
            }
            case 2 -> {
                // pct% * number = ans => number = k * denom, ans = k * num
                int maxK = Math.max(1, 999 / Math.max(1, denom));
                int k = RecipeHelper.nextIntInclusive(rng, 1, Math.min(40, maxK));
                int number = k * denom;
                int ans = k * num;
                yield new DraftQuestion(
                        pct + "% × " + number + " = {BANK}",
                        String.valueOf(ans),
                        AnswerSpec.integer(4),
                        "PCT_T2:" + pct + "*" + number,
                        6.5,
                        "PERCENTAGE_MUL"
                );
            }
            case 3 -> {
                // number / pct% = ans => number / (num/denom) = k * denom (with number = k * num >= 1)
                int maxK = Math.max(1, 999 / Math.max(1, denom));
                int k = RecipeHelper.nextIntInclusive(rng, 1, Math.min(30, maxK));
                int number = k * num;
                int ans = k * denom;
                yield new DraftQuestion(
                        number + " ÷ " + pct + "% = {BANK}",
                        String.valueOf(ans),
                        AnswerSpec.integer(4),
                        "PCT_T3:" + number + "/" + pct,
                        7.0,
                        "PERCENTAGE_DIV"
                );
            }
            default -> {
                String[] pick = EXACT_DEC_TO_PCT[rng.nextInt(EXACT_DEC_TO_PCT.length)];
                yield new DraftQuestion(
                        pick[0] + " = {BANK}%",
                        pick[1],
                        AnswerSpec.integer(3),
                        "PCT_T4:" + pick[0],
                        5.8,
                        "PERCENTAGE_CONVERT"
                );
            }
        };
    }
}
