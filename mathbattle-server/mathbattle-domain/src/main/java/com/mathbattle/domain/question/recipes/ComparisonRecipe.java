package com.mathbattle.domain.question.recipes;

import com.mathbattle.domain.question.AnswerSpec;
import com.mathbattle.domain.question.ExactMath;
import com.mathbattle.domain.question.ModeSpec;
import com.mathbattle.domain.question.QuestionRecipe;
import com.mathbattle.domain.user.ClientCapability;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Random;
import java.util.Set;

/**
 * Handles comparison modes: 1, 2, 5, 6, 8, 13, 20 (fractions), 21 (decimals).
 */
public final class ComparisonRecipe implements QuestionRecipe {

    @Override
    public DraftQuestion generate(ModeSpec mode, Random rng, int slotIndex, int totalSlots, Set<ClientCapability> caps) {
        String variant = mode.recipeParams() != null && mode.recipeParams().containsKey("variant")
                ? String.valueOf(mode.recipeParams().get("variant"))
                : "INT";

        return switch (variant) {
            case "FRACTION" -> generateFractionComparison(mode, rng, slotIndex, totalSlots);
            case "DECIMAL" -> generateDecimalComparison(mode, rng, slotIndex, totalSlots);
            default -> generateIntComparison(mode, rng, slotIndex, totalSlots);
        };
    }

    private DraftQuestion generateIntComparison(ModeSpec mode, Random rng, int slotIndex, int totalSlots) {
        int maxVal = RecipeHelper.intParam(mode, "maxVal", 10);
        boolean largeMix = RecipeHelper.boolParam(mode, "largeMix", false);

        int upper = (largeMix && rng.nextBoolean()) ? 1_000_000 : maxVal;
        int a = RecipeHelper.nextIntInclusive(rng, 0, upper);
        int b;

        // Encourage ~18% equality cases cleanly across slots
        boolean wantEqual = (totalSlots > 0 && slotIndex == totalSlots - 1 && rng.nextInt(3) == 0)
                || rng.nextInt(6) == 0;
        if (wantEqual) {
            b = a;
        } else {
            b = RecipeHelper.nextIntInclusive(rng, 0, upper);
        }

        String ans = a > b ? ">" : (a < b ? "<" : "=");
        String prompt = a + " {BANK} " + b;
        double diff = Math.min(9.0, 1.0 + Math.log10(Math.max(10, upper)));
        return new DraftQuestion(
                prompt,
                ans,
                AnswerSpec.relation(),
                "CMP_INT:" + a + ":" + b,
                diff,
                "CMP_INT_" + mode.modeId()
        );
    }

    private DraftQuestion generateFractionComparison(ModeSpec mode, Random rng, int slotIndex, int totalSlots) {
        int d1 = RecipeHelper.nextIntInclusive(rng, 2, 10);
        int n1 = RecipeHelper.nextIntInclusive(rng, 1, 10);
        ExactMath.Rational f1 = ExactMath.Rational.of(n1, d1);

        ExactMath.Rational f2;
        if (rng.nextInt(6) == 0) {
            // Equivalent unreduced form or identical fraction for "=" cases
            int factor = RecipeHelper.nextIntInclusive(rng, 1, 3);
            f2 = ExactMath.Rational.of(f1.numerator().intValueExact() * factor,
                    f1.denominator().intValueExact() * factor);
            String s2 = (f1.numerator().intValueExact() * factor) + "/" + (f1.denominator().intValueExact() * factor);
            String s1 = f1.toDisplayString();
            return new DraftQuestion(
                    s1 + " {BANK} " + s2,
                    "=",
                    AnswerSpec.relation(),
                    "CMP_FRAC:" + s1 + ":" + s2,
                    6.0,
                    "CMP_FRACTION"
            );
        }

        int d2 = RecipeHelper.nextIntInclusive(rng, 2, 10);
        int n2 = RecipeHelper.nextIntInclusive(rng, 1, 10);
        f2 = ExactMath.Rational.of(n2, d2);
        int cmp = f1.compareTo(f2);
        String ans = cmp > 0 ? ">" : (cmp < 0 ? "<" : "=");
        String s1 = f1.toDisplayString();
        String s2 = f2.toDisplayString();
        return new DraftQuestion(
                s1 + " {BANK} " + s2,
                ans,
                AnswerSpec.relation(),
                "CMP_FRAC:" + s1 + ":" + s2,
                6.2,
                "CMP_FRACTION"
        );
    }

    private DraftQuestion generateDecimalComparison(ModeSpec mode, Random rng, int slotIndex, int totalSlots) {
        int places = RecipeHelper.nextIntInclusive(rng, 1, 3);
        int scale = (int) Math.pow(10, places);
        int aInt = RecipeHelper.nextIntInclusive(rng, 1, 99 * scale);
        BigDecimal a = BigDecimal.valueOf(aInt, places);

        BigDecimal b;
        if (rng.nextInt(6) == 0) {
            b = a.setScale(places, RoundingMode.UNNECESSARY);
        } else {
            int bInt = RecipeHelper.nextIntInclusive(rng, 1, 99 * scale);
            b = BigDecimal.valueOf(bInt, places);
        }

        int cmp = a.compareTo(b);
        String ans = cmp > 0 ? ">" : (cmp < 0 ? "<" : "=");
        String aStr = a.toPlainString();
        String bStr = b.toPlainString();
        return new DraftQuestion(
                aStr + " {BANK} " + bStr,
                ans,
                AnswerSpec.relation(),
                "CMP_DEC:" + aStr + ":" + bStr,
                5.5,
                "CMP_DECIMAL"
        );
    }
}
