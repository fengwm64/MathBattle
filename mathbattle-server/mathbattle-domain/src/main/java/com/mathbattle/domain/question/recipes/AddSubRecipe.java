package com.mathbattle.domain.question.recipes;

import com.mathbattle.domain.question.AnswerSpec;
import com.mathbattle.domain.question.ModeSpec;
import com.mathbattle.domain.question.QuestionRecipe;
import com.mathbattle.domain.user.ClientCapability;

import java.util.Random;
import java.util.Set;

/**
 * Handles integer addition & subtraction modes: 3, 4, 7, 9, 10 (carry/borrow), 14 (hundreds/thousands <= 9900), 16 (2-3 digit <= 9999).
 */
public final class AddSubRecipe implements QuestionRecipe {

    @Override
    public DraftQuestion generate(ModeSpec mode, Random rng, int slotIndex, int totalSlots, Set<ClientCapability> caps) {
        String variant = mode.recipeParams() != null && mode.recipeParams().containsKey("variant")
                ? String.valueOf(mode.recipeParams().get("variant"))
                : "BOUNDED";

        return switch (variant) {
            case "CARRY_BORROW_100" -> generateCarryBorrow100(mode, rng);
            case "ROUND_HUNDREDS_THOUSANDS" -> generateRoundHundredsThousands(mode, rng);
            case "MULTI_DIGIT_2_3" -> generateMultiDigit23(mode, rng);
            default -> generateBounded(mode, rng);
        };
    }

    private DraftQuestion generateBounded(ModeSpec mode, Random rng) {
        int maxSum = RecipeHelper.intParam(mode, "maxSum", 20);
        boolean isAdd = rng.nextBoolean();
        int a;
        int b;
        int result;

        if (isAdd) {
            a = RecipeHelper.nextIntInclusive(rng, 0, maxSum);
            b = RecipeHelper.nextIntInclusive(rng, 0, maxSum - a);
            result = a + b;
        } else {
            a = RecipeHelper.nextIntInclusive(rng, 0, maxSum);
            b = RecipeHelper.nextIntInclusive(rng, 0, a);
            result = a - b;
        }

        String op = isAdd ? "+" : "-";
        int maxDigits = String.valueOf(maxSum).length();
        return new DraftQuestion(
                a + " " + op + " " + b + " = {BANK}",
                String.valueOf(result),
                AnswerSpec.integer(Math.min(4, maxDigits)),
                "ADDSUB:" + a + op + b,
                mode.difficulty() + (isAdd ? 0.2 : 0.4),
                "ADDSUB_M" + mode.modeId()
        );
    }

    private DraftQuestion generateCarryBorrow100(ModeSpec mode, Random rng) {
        boolean isAdd = rng.nextBoolean();
        int a;
        int b;
        int result;
        if (isAdd) {
            int aUnits = RecipeHelper.nextIntInclusive(rng, 1, 9);
            int bUnits = RecipeHelper.nextIntInclusive(rng, 10 - aUnits, 9);
            int aTens = RecipeHelper.nextIntInclusive(rng, 0, 8);
            int bTens = RecipeHelper.nextIntInclusive(rng, 0, 8 - aTens);
            a = aTens * 10 + aUnits;
            b = bTens * 10 + bUnits;
            result = a + b;
        } else {
            int aUnits = RecipeHelper.nextIntInclusive(rng, 0, 8);
            int bUnits = RecipeHelper.nextIntInclusive(rng, aUnits + 1, 9);
            int aTens = RecipeHelper.nextIntInclusive(rng, 1, 9);
            int bTens = RecipeHelper.nextIntInclusive(rng, 0, aTens - 1);
            a = aTens * 10 + aUnits;
            b = bTens * 10 + bUnits;
            result = a - b;
        }
        String op = isAdd ? "+" : "-";
        return new DraftQuestion(
                a + " " + op + " " + b + " = {BANK}",
                String.valueOf(result),
                AnswerSpec.integer(2),
                "ADDSUB_CB:" + a + op + b,
                4.2,
                "ADDSUB_CARRY_BORROW"
        );
    }

    /**
     * Mode 14: strictly constrained 0 <= result <= 9900 (eliminates 5-digit answers like 10800).
     */
    private DraftQuestion generateRoundHundredsThousands(ModeSpec mode, Random rng) {
        boolean isAdd = rng.nextBoolean();
        int a;
        int b;
        int result;
        if (isAdd) {
            // Pick total <= 9900 as a multiple of 100
            int sumUnits = RecipeHelper.nextIntInclusive(rng, 2, 99);
            int aUnits = RecipeHelper.nextIntInclusive(rng, 1, sumUnits - 1);
            int bUnits = sumUnits - aUnits;
            a = aUnits * 100;
            b = bUnits * 100;
            result = a + b;
        } else {
            int aUnits = rng.nextBoolean()
                    ? RecipeHelper.nextIntInclusive(rng, 2, 9) * 10
                    : RecipeHelper.nextIntInclusive(rng, 2, 99);
            int bUnits = rng.nextBoolean()
                    ? RecipeHelper.nextIntInclusive(rng, 1, Math.max(1, aUnits / 10)) * 10
                    : RecipeHelper.nextIntInclusive(rng, 1, aUnits);
            if (bUnits > aUnits) {
                bUnits = aUnits;
            }
            a = aUnits * 100;
            b = bUnits * 100;
            result = a - b;
        }
        String op = isAdd ? "+" : "-";
        return new DraftQuestion(
                a + " " + op + " " + b + " = {BANK}",
                String.valueOf(result),
                AnswerSpec.integer(4),
                "ADDSUB_ROUND:" + a + op + b,
                4.5,
                "ADDSUB_ROUND"
        );
    }

    /**
     * Mode 16: 2-3 digit add/sub strictly bounded 0 <= result <= 9999.
     */
    private DraftQuestion generateMultiDigit23(ModeSpec mode, Random rng) {
        boolean isAdd = rng.nextBoolean();
        int a = rng.nextBoolean()
                ? RecipeHelper.nextIntInclusive(rng, 10, 99)
                : RecipeHelper.nextIntInclusive(rng, 100, 999);
        int b = rng.nextBoolean()
                ? RecipeHelper.nextIntInclusive(rng, 10, 99)
                : RecipeHelper.nextIntInclusive(rng, 100, 999);

        int result;
        if (isAdd) {
            result = a + b; // max 1998 <= 9999
        } else {
            if (b > a) {
                int tmp = a;
                a = b;
                b = tmp;
            }
            result = a - b;
        }
        String op = isAdd ? "+" : "-";
        return new DraftQuestion(
                a + " " + op + " " + b + " = {BANK}",
                String.valueOf(result),
                AnswerSpec.integer(4),
                "ADDSUB_23:" + a + op + b,
                4.8,
                "ADDSUB_MULTI_DIGIT"
        );
    }
}
