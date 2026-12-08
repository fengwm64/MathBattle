package com.mathbattle.domain.question.recipes;

import com.mathbattle.domain.question.AnswerSpec;
import com.mathbattle.domain.question.ExactMath;
import com.mathbattle.domain.question.ModeSpec;
import com.mathbattle.domain.question.QuestionRecipe;
import com.mathbattle.domain.user.ClientCapability;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * Mode 18: Mixed operations using bounded ExactMath.MixedExpression AST.
 */
public final class MixedAstRecipe implements QuestionRecipe {

    private static final List<List<ExactMath.Op>> TEMPLATES = List.of(
            List.of(ExactMath.Op.ADD, ExactMath.Op.MUL),
            List.of(ExactMath.Op.MUL, ExactMath.Op.ADD),
            List.of(ExactMath.Op.MUL, ExactMath.Op.SUB),
            List.of(ExactMath.Op.ADD, ExactMath.Op.DIV),
            List.of(ExactMath.Op.SUB, ExactMath.Op.MUL),
            List.of(ExactMath.Op.DIV, ExactMath.Op.ADD),
            List.of(ExactMath.Op.ADD, ExactMath.Op.MUL, ExactMath.Op.SUB),
            List.of(ExactMath.Op.MUL, ExactMath.Op.ADD, ExactMath.Op.DIV)
    );

    @Override
    public DraftQuestion generate(ModeSpec mode, Random rng, int slotIndex, int totalSlots, Set<ClientCapability> caps) {
        for (int attempt = 0; attempt < 64; attempt++) {
            List<ExactMath.Op> ops = TEMPLATES.get(rng.nextInt(TEMPLATES.size()));
            List<Integer> operands = new ArrayList<>(ops.size() + 1);
            operands.add(RecipeHelper.nextIntInclusive(rng, 2, 25));

            for (int i = 0; i < ops.size(); i++) {
                ExactMath.Op op = ops.get(i);
                switch (op) {
                    case ADD, SUB -> operands.add(RecipeHelper.nextIntInclusive(rng, 1, 25));
                    case MUL -> operands.add(RecipeHelper.nextIntInclusive(rng, 2, 9));
                    case DIV -> {
                        int divisor = RecipeHelper.nextIntInclusive(rng, 2, 9);
                        // Ensure the preceding term is an exact multiple of divisor without mutating prior non-term ops
                        int prev = operands.get(i);
                        int quotient = Math.max(1, prev % 12 + 1);
                        if (i > 0 && ops.get(i - 1) == ExactMath.Op.MUL) {
                            // Adjust current divisor or keep simple exact chain
                            operands.set(i, quotient);
                        }
                        operands.set(i, quotient * divisor);
                        operands.add(divisor);
                    }
                }
            }

            ExactMath.MixedExpression expr = new ExactMath.MixedExpression(operands, ops);
            try {
                int answer = expr.evaluateExactNonNegativeInt();
                if (answer >= 0 && answer <= 9999) {
                    String prompt = expr.formatPrompt();
                    int maxDigits = Math.max(2, String.valueOf(answer).length());
                    return new DraftQuestion(
                            prompt,
                            String.valueOf(answer),
                            AnswerSpec.integer(Math.min(4, maxDigits)),
                            "MIXED:" + prompt,
                            5.8,
                            "MIXED_AST"
                    );
                }
            } catch (ArithmeticException ignored) {
                // Rejection sample invalid negative/non-exact combinations cleanly
            }
        }

        // Deterministic guaranteed fallback
        ExactMath.MixedExpression fallback = new ExactMath.MixedExpression(
                List.of(12, 3, 4),
                List.of(ExactMath.Op.ADD, ExactMath.Op.MUL)
        );
        return new DraftQuestion(
                fallback.formatPrompt(),
                "24",
                AnswerSpec.integer(3),
                "MIXED_FALLBACK",
                5.0,
                "MIXED_AST"
        );
    }
}
