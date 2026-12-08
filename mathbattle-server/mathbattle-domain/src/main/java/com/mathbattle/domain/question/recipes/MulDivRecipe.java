package com.mathbattle.domain.question.recipes;

import com.mathbattle.domain.question.AnswerSpec;
import com.mathbattle.domain.question.ModeSpec;
import com.mathbattle.domain.question.QuestionRecipe;
import com.mathbattle.domain.user.ClientCapability;

import java.util.Random;
import java.util.Set;

/**
 * Handles multiplication & division modes:
 * 11 (table mul), 12 (table div), 15 (div with remainder - explicit quotient prompt),
 * 17 (multi-digit x 1-digit <= 9999), 19 (multi-digit / 1-digit <= 999),
 * 23 (multi-digit mul <= 9999), 24 (multi-digit div <= 999), 27 (int mul/div <= 9999).
 */
public final class MulDivRecipe implements QuestionRecipe {

    @Override
    public DraftQuestion generate(ModeSpec mode, Random rng, int slotIndex, int totalSlots, Set<ClientCapability> caps) {
        String variant = mode.recipeParams() != null && mode.recipeParams().containsKey("variant")
                ? String.valueOf(mode.recipeParams().get("variant"))
                : "TABLE_MUL";

        return switch (variant) {
            case "TABLE_MUL" -> genMul(mode, rng, 1, 9, 1, 9, 2);
            case "TABLE_DIV" -> genExactDiv(mode, rng, 1, 9, 1, 9, 1);
            case "DIV_REMAINDER" -> genDivWithRemainder(rng);
            case "MULTI_BY_ONE_MUL" -> genMul(mode, rng, 10, 999, 2, 9, 4);
            case "MULTI_BY_ONE_DIV" -> genExactDiv(mode, rng, 2, 9, 2, 999, 3);
            case "MULTI_DIGIT_MUL" -> genBoundedMultiDigitMul(mode, rng);
            case "MULTI_DIGIT_DIV" -> genMultiDigitDiv(mode, rng);
            case "INT_MUL_DIV" -> rng.nextBoolean() ? genMentalMul(mode, rng) : genMultiDigitDiv(mode, rng);
            default -> throw new IllegalArgumentException("Unknown MulDiv variant: " + variant);
        };
    }

    private DraftQuestion genMul(ModeSpec mode, Random rng, int minA, int maxA, int minB, int maxB, int maxDigits) {
        int a = RecipeHelper.nextIntInclusive(rng, minA, maxA);
        int maxAllowedB = Math.min(maxB, 9999 / Math.max(1, a));
        int b = RecipeHelper.nextIntInclusive(rng, Math.min(minB, maxAllowedB), Math.max(minB, maxAllowedB));
        int ans = a * b;
        return new DraftQuestion(
                a + " × " + b + " = {BANK}",
                String.valueOf(ans),
                AnswerSpec.integer(maxDigits),
                "MUL:" + a + "x" + b,
                mode.difficulty() + 0.5,
                "MUL_M" + mode.modeId()
        );
    }

    private DraftQuestion genBoundedMultiDigitMul(ModeSpec mode, Random rng) {
        int a;
        int b;
        int pick = rng.nextInt(10);
        if (pick < 6) {
            // 2-digit x 2-digit: max 99 * 99 = 9801 <= 9999
            a = RecipeHelper.nextIntInclusive(rng, 10, 99);
            b = RecipeHelper.nextIntInclusive(rng, 10, 99);
        } else if (pick < 8) {
            // 3-digit x 2-digit constrained strictly so product <= 9999
            a = RecipeHelper.nextIntInclusive(rng, 100, 499);
            int maxB = Math.max(10, 9999 / a);
            b = RecipeHelper.nextIntInclusive(rng, 10, Math.min(99, maxB));
        } else {
            a = RecipeHelper.nextIntInclusive(rng, 10, 99);
            b = RecipeHelper.nextIntInclusive(rng, 2, 9);
        }
        int ans = a * b;
        return new DraftQuestion(
                a + " × " + b + " = {BANK}",
                String.valueOf(ans),
                AnswerSpec.integer(4),
                "MUL23:" + a + "x" + b,
                6.5,
                "MUL_MULTI"
        );
    }

    private DraftQuestion genMentalMul(ModeSpec mode, Random rng) {
        int[] special = {11, 22, 25, 33, 44, 50, 55, 75};
        int a = RecipeHelper.nextIntInclusive(rng, 10, 99);
        int b = rng.nextBoolean() ? special[rng.nextInt(special.length)] : RecipeHelper.nextIntInclusive(rng, 2, 99);
        int ans = a * b; // max 99 * 99 = 9801 <= 9999
        return new DraftQuestion(
                a + " × " + b + " = {BANK}",
                String.valueOf(ans),
                AnswerSpec.integer(4),
                "MUL27:" + a + "x" + b,
                6.8,
                "MUL_MENTAL"
        );
    }

    private DraftQuestion genExactDiv(ModeSpec mode, Random rng, int minDivisor, int maxDivisor,
                                      int minQuotient, int maxQuotient, int maxDigits) {
        int divisor = RecipeHelper.nextIntInclusive(rng, minDivisor, maxDivisor);
        int maxAllowedQ = Math.min(maxQuotient, 9999 / divisor);
        int quotient = RecipeHelper.nextIntInclusive(rng, minQuotient, Math.max(minQuotient, maxAllowedQ));
        int dividend = quotient * divisor;
        return new DraftQuestion(
                dividend + " ÷ " + divisor + " = {BANK}",
                String.valueOf(quotient),
                AnswerSpec.integer(maxDigits),
                "DIV:" + dividend + "/" + divisor,
                mode.difficulty() + 0.6,
                "DIV_M" + mode.modeId()
        );
    }

    private DraftQuestion genMultiDigitDiv(ModeSpec mode, Random rng) {
        int divisor;
        int quotient;
        int roll = rng.nextInt(10);
        if (roll < 4) {
            divisor = RecipeHelper.nextIntInclusive(rng, 2, 9);
            quotient = RecipeHelper.nextIntInclusive(rng, 10, 99);
        } else if (roll < 8) {
            divisor = RecipeHelper.nextIntInclusive(rng, 2, 9);
            quotient = RecipeHelper.nextIntInclusive(rng, 100, Math.min(999, 9999 / divisor));
        } else {
            divisor = RecipeHelper.nextIntInclusive(rng, 10, 99);
            quotient = RecipeHelper.nextIntInclusive(rng, 10, Math.min(99, 9999 / divisor));
        }
        int dividend = quotient * divisor;
        return new DraftQuestion(
                dividend + " ÷ " + divisor + " = {BANK}",
                String.valueOf(quotient),
                AnswerSpec.integer(3),
                "DIV_MD:" + dividend + "/" + divisor,
                6.4,
                "DIV_MULTI"
        );
    }

    /**
     * Mode 15: explicit prompt specifying quotient so format is unambiguous.
     */
    private DraftQuestion genDivWithRemainder(Random rng) {
        int divisor = RecipeHelper.nextIntInclusive(rng, 2, 9);
        int quotient = RecipeHelper.nextIntInclusive(rng, 1, 15);
        int remainder = RecipeHelper.nextIntInclusive(rng, 1, divisor - 1);
        int dividend = quotient * divisor + remainder;
        String prompt = "求商：" + dividend + " ÷ " + divisor + " = {BANK} ...... " + remainder;
        return new DraftQuestion(
                prompt,
                String.valueOf(quotient),
                AnswerSpec.integer(2),
                "DIV_REM:" + dividend + "/" + divisor,
                4.8,
                "DIV_REMAINDER"
        );
    }
}
