package com.mathbattle.domain.question.recipes;

import com.mathbattle.domain.question.AnswerSpec;
import com.mathbattle.domain.question.ExactMath;
import com.mathbattle.domain.question.ModeSpec;
import com.mathbattle.domain.question.QuestionRecipe;
import com.mathbattle.domain.user.ClientCapability;

import java.util.Random;
import java.util.Set;

/**
 * Handles fraction modes: 25 (same-denom add/sub), 30 (simplify & division), 31 (unlike-denom add/sub).
 */
public final class FractionRecipe implements QuestionRecipe {

    @Override
    public DraftQuestion generate(ModeSpec mode, Random rng, int slotIndex, int totalSlots, Set<ClientCapability> caps) {
        String variant = mode.recipeParams() != null && mode.recipeParams().containsKey("variant")
                ? String.valueOf(mode.recipeParams().get("variant"))
                : "SAME_DENOM";

        return switch (variant) {
            case "SIMPLIFY_DIV" -> generateSimplifyOrDiv(rng);
            case "UNLIKE_DENOM" -> generateUnlikeDenom(rng);
            default -> generateSameDenom(rng);
        };
    }

    private DraftQuestion generateSameDenom(Random rng) {
        int denom = RecipeHelper.nextIntInclusive(rng, 2, 12);
        boolean isAdd = rng.nextBoolean();
        int n1 = RecipeHelper.nextIntInclusive(rng, 1, denom - 1);
        int n2 = isAdd
                ? RecipeHelper.nextIntInclusive(rng, 1, denom - 1)
                : RecipeHelper.nextIntInclusive(rng, 1, n1);

        ExactMath.Rational f1 = ExactMath.Rational.of(n1, denom);
        ExactMath.Rational f2 = ExactMath.Rational.of(n2, denom);
        ExactMath.Rational res = isAdd ? f1.add(f2) : f1.subtract(f2);

        String op = isAdd ? "+" : "-";
        String prompt = n1 + "/" + denom + " " + op + " " + n2 + "/" + denom + " = {BANK}";
        AnswerSpec spec = res.isInteger() ? AnswerSpec.integer(1) : AnswerSpec.fraction(true);
        return new DraftQuestion(
                prompt,
                res.toDisplayString(),
                spec,
                "FRAC_SAME:" + n1 + "/" + denom + op + n2 + "/" + denom,
                5.4,
                "FRACTION_SAME_DENOM"
        );
    }

    private DraftQuestion generateUnlikeDenom(Random rng) {
        for (int attempt = 0; attempt < 64; attempt++) {
            int d1 = RecipeHelper.nextIntInclusive(rng, 2, 9);
            int d2 = RecipeHelper.nextIntInclusive(rng, 2, 9);
            if (d1 == d2) {
                continue;
            }
            int n1 = RecipeHelper.nextIntInclusive(rng, 1, d1 - 1);
            int n2 = RecipeHelper.nextIntInclusive(rng, 1, d2 - 1);
            ExactMath.Rational f1 = ExactMath.Rational.of(n1, d1);
            ExactMath.Rational f2 = ExactMath.Rational.of(n2, d2);

            boolean isAdd = rng.nextBoolean();
            if (!isAdd && f1.compareTo(f2) < 0) {
                ExactMath.Rational tmp = f1;
                f1 = f2;
                f2 = tmp;
                int tn = n1; n1 = n2; n2 = tn;
                int td = d1; d1 = d2; d2 = td;
            }

            ExactMath.Rational res = isAdd ? f1.add(f2) : f1.subtract(f2);
            String ans = res.toDisplayString();
            if (res.isInteger() || ans.length() <= 5) {
                String op = isAdd ? "+" : "-";
                String prompt = n1 + "/" + d1 + " " + op + " " + n2 + "/" + d2 + " = {BANK}";
                AnswerSpec spec = res.isInteger() ? AnswerSpec.integer(1) : AnswerSpec.fraction(true);
                return new DraftQuestion(
                        prompt,
                        ans,
                        spec,
                        "FRAC_UNLIKE:" + n1 + "/" + d1 + op + n2 + "/" + d2,
                        6.8,
                        "FRACTION_UNLIKE_DENOM"
                );
            }
        }

        return new DraftQuestion(
                "1/2 + 1/3 = {BANK}",
                "5/6",
                AnswerSpec.fraction(true),
                "FRAC_UNLIKE_FALLBACK",
                6.0,
                "FRACTION_UNLIKE_DENOM"
        );
    }

    private DraftQuestion generateSimplifyOrDiv(Random rng) {
        int n;
        int d;
        do {
            d = RecipeHelper.nextIntInclusive(rng, 2, 9);
            n = RecipeHelper.nextIntInclusive(rng, 1, d - 1);
        } while (RecipeHelper.gcd(n, d) != 1);

        int maxFactor = Math.min(5, 99 / d);
        int factor = RecipeHelper.nextIntInclusive(rng, 2, Math.max(2, maxFactor));
        int fn = n * factor;
        int fd = d * factor;
        String simplified = n + "/" + d;

        boolean simplifyForm = rng.nextBoolean();
        String prompt = simplifyForm
                ? fn + "/" + fd + " = {BANK}"
                : fn + " ÷ " + fd + " = {BANK}";
        return new DraftQuestion(
                prompt,
                simplified,
                AnswerSpec.fraction(true),
                "FRAC_SIMP:" + (simplifyForm ? "S:" : "D:") + fn + "/" + fd,
                6.2,
                "FRACTION_SIMPLIFY"
        );
    }
}
