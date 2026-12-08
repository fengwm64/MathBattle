package com.mathbattle.domain.question.recipes;

import com.mathbattle.domain.question.AnswerSpec;
import com.mathbattle.domain.question.ModeSpec;
import com.mathbattle.domain.question.QuestionRecipe;
import com.mathbattle.domain.user.ClientCapability;

import java.util.Random;
import java.util.Set;

/**
 * Mode 22: Large number unit conversion (INTEGER) and comparison (RELATION).
 * Demonstrates heterogeneous per-question AnswerSpec within a single mode.
 */
public final class LargeNumberRecipe implements QuestionRecipe {

    @Override
    public DraftQuestion generate(ModeSpec mode, Random rng, int slotIndex, int totalSlots, Set<ClientCapability> caps) {
        if (rng.nextBoolean()) {
            boolean useYi = rng.nextBoolean();
            String unit = useYi ? "亿" : "万";
            int converted = useYi
                    ? RecipeHelper.nextIntInclusive(rng, 1, 99)
                    : RecipeHelper.nextIntInclusive(rng, 1, 9999);
            long original = useYi ? (long) converted * 100_000_000L : (long) converted * 10_000L;
            String prompt = original + " = ({BANK}) " + unit;
            return new DraftQuestion(
                    prompt,
                    String.valueOf(converted),
                    AnswerSpec.integer(4),
                    "LARGE_CONV:" + original + ":" + unit,
                    5.8,
                    "LARGE_NUM_CONVERT"
            );
        }

        boolean unit1Yi = rng.nextBoolean();
        boolean unit2Yi = rng.nextBoolean();
        int v1 = unit1Yi ? RecipeHelper.nextIntInclusive(rng, 1, 99) : RecipeHelper.nextIntInclusive(rng, 1, 9999);
        int v2;
        if (unit1Yi != unit2Yi && rng.nextInt(4) == 0) {
            // Equal cross-unit edge case: e.g. 1亿 = 10000万 -> keep within 9999 or generate 2亿 vs 9999万
            v2 = unit2Yi ? RecipeHelper.nextIntInclusive(rng, 1, 99) : RecipeHelper.nextIntInclusive(rng, 1, 9999);
        } else {
            v2 = unit2Yi ? RecipeHelper.nextIntInclusive(rng, 1, 99) : RecipeHelper.nextIntInclusive(rng, 1, 9999);
        }
        long a1 = v1 * (unit1Yi ? 100_000_000L : 10_000L);
        long a2 = v2 * (unit2Yi ? 100_000_000L : 10_000L);
        String ans = a1 > a2 ? ">" : (a1 < a2 ? "<" : "=");
        String s1 = v1 + (unit1Yi ? "亿" : "万");
        String s2 = v2 + (unit2Yi ? "亿" : "万");
        return new DraftQuestion(
                s1 + " {BANK} " + s2,
                ans,
                AnswerSpec.relation(),
                "LARGE_CMP:" + s1 + ":" + s2,
                6.0,
                "LARGE_NUM_COMPARE"
        );
    }
}
