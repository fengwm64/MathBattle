package com.mathbattle.domain.question.recipes;

import com.mathbattle.domain.question.AnswerSpec;
import com.mathbattle.domain.question.ExactMath;
import com.mathbattle.domain.question.ModeSpec;
import com.mathbattle.domain.question.QuestionRecipe;
import com.mathbattle.domain.user.ClientCapability;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * Handles modes 26 (decimal add/sub), 28 (decimal mul), 29 (decimal div), and 33 (3.14 & squares).
 * Guarantees HANDWRITING_17 compatibility via exact-integer or 1-digit FIXED_DIGIT_BLANK,
 * and unlocks full DECIMAL answers when ClientCapability.DECIMAL_KEYPAD is declared.
 */
public final class DecimalAndPiRecipe implements QuestionRecipe {

    private static final BigDecimal PI = new BigDecimal("3.14");
    private static final int[] PI_MULTIPLIERS = {2, 3, 4, 5, 6, 7, 8, 9, 12, 15, 16, 20, 25, 50, 100, 200};
    private static final int[] SQUARE_BASES = {2, 3, 4, 5, 6, 7, 8, 9};

    @Override
    public DraftQuestion generate(ModeSpec mode, Random rng, int slotIndex, int totalSlots, Set<ClientCapability> caps) {
        boolean hasDecimalKeypad = caps != null && caps.contains(ClientCapability.DECIMAL_KEYPAD);
        String variant = mode.recipeParams() != null && mode.recipeParams().containsKey("variant")
                ? String.valueOf(mode.recipeParams().get("variant"))
                : "DEC_ADD_SUB";

        return switch (variant) {
            case "DEC_ADD_SUB" -> generateDecimalAddSub(rng, hasDecimalKeypad);
            case "DEC_MUL" -> generateDecimalMul(rng, hasDecimalKeypad);
            case "DEC_DIV" -> generateDecimalDiv(rng, hasDecimalKeypad);
            case "PI_SQUARES" -> generatePiAndSquares(rng, hasDecimalKeypad);
            default -> throw new IllegalArgumentException("Unknown DecimalAndPi variant: " + variant);
        };
    }

    private DraftQuestion generateDecimalAddSub(Random rng, boolean hasKeypad) {
        boolean isAdd = rng.nextBoolean();
        if (!hasKeypad && rng.nextInt(3) == 0) {
            // Exact integer-result decimal add/sub (100% handwritten integer)
            if (isAdd) {
                int places = rng.nextBoolean() ? 1 : 2;
                int scale = places == 1 ? 10 : 100;
                int fracA = RecipeHelper.nextIntInclusive(rng, 1, scale - 1);
                int fracB = scale - fracA;
                int intA = RecipeHelper.nextIntInclusive(rng, 0, 20);
                int intB = RecipeHelper.nextIntInclusive(rng, 0, 20);
                BigDecimal a = BigDecimal.valueOf((long) intA * scale + fracA, places);
                BigDecimal b = BigDecimal.valueOf((long) intB * scale + fracB, places);
                BigDecimal sum = a.add(b);
                String sumStr = ExactMath.formatDecimal(sum);
                return new DraftQuestion(
                        ExactMath.formatDecimal(a) + " + " + ExactMath.formatDecimal(b) + " = {BANK}",
                        sumStr,
                        AnswerSpec.integer(3),
                        "DEC_AS_INT:" + a + "+" + b,
                        5.6,
                        "DECIMAL_ADD_SUB"
                );
            } else {
                int places = rng.nextBoolean() ? 1 : 2;
                int scale = places == 1 ? 10 : 100;
                int frac = RecipeHelper.nextIntInclusive(rng, 1, scale - 1);
                int intB = RecipeHelper.nextIntInclusive(rng, 1, 15);
                int intA = intB + RecipeHelper.nextIntInclusive(rng, 1, 20);
                BigDecimal a = BigDecimal.valueOf((long) intA * scale + frac, places);
                BigDecimal b = BigDecimal.valueOf((long) intB * scale + frac, places);
                String diffStr = ExactMath.formatDecimal(a.subtract(b));
                return new DraftQuestion(
                        ExactMath.formatDecimal(a) + " - " + ExactMath.formatDecimal(b) + " = {BANK}",
                        diffStr,
                        AnswerSpec.integer(3),
                        "DEC_AS_INT:" + a + "-" + b,
                        5.8,
                        "DECIMAL_ADD_SUB"
                );
            }
        }

        int places = rng.nextBoolean() ? 1 : 2;
        int scale = places == 1 ? 10 : 100;
        int aInt = RecipeHelper.nextIntInclusive(rng, 1, 50 * scale);
        int bInt = isAdd ? RecipeHelper.nextIntInclusive(rng, 1, 50 * scale) : RecipeHelper.nextIntInclusive(rng, 1, aInt);
        BigDecimal a = BigDecimal.valueOf(aInt, places);
        BigDecimal b = BigDecimal.valueOf(bInt, places);
        BigDecimal res = isAdd ? a.add(b) : a.subtract(b);
        String op = isAdd ? "+" : "-";
        String expr = ExactMath.formatDecimal(a) + " " + op + " " + ExactMath.formatDecimal(b);
        return formatDecimalOrBlank(expr, res, hasKeypad, "DEC_AS:" + expr, 5.9, "DECIMAL_ADD_SUB");
    }

    private DraftQuestion generateDecimalMul(Random rng, boolean hasKeypad) {
        if (!hasKeypad && rng.nextInt(3) == 0) {
            // Exact integer products (e.g., 1.25 x 8 = 10, 0.25 x 12 = 3)
            int[][] pairs = {
                    {5, 1, 2}, {5, 1, 4}, {5, 1, 6}, {5, 1, 8}, {5, 1, 12},
                    {25, 2, 4}, {25, 2, 8}, {25, 2, 12}, {25, 2, 16},
                    {125, 2, 4}, {125, 2, 8}, {15, 1, 2}, {15, 1, 4}, {15, 1, 6},
                    {2, 1, 5}, {4, 1, 5}, {6, 1, 5}, {8, 1, 5}
            };
            int[] pick = pairs[rng.nextInt(pairs.length)];
            BigDecimal a = BigDecimal.valueOf(pick[0], pick[1]);
            int mult = pick[2] * RecipeHelper.nextIntInclusive(rng, 1, 3);
            BigDecimal b = BigDecimal.valueOf(mult);
            BigDecimal res = a.multiply(b);
            String resStr = ExactMath.formatDecimal(res);
            String expr = ExactMath.formatDecimal(a) + " × " + ExactMath.formatDecimal(b);
            return new DraftQuestion(
                    expr + " = {BANK}",
                    resStr,
                    AnswerSpec.integer(4),
                    "DEC_MUL_INT:" + expr,
                    6.4,
                    "DECIMAL_MUL"
            );
        }

        int placesA = rng.nextBoolean() ? 1 : 2;
        int placesB = rng.nextInt(2);
        int aInt = RecipeHelper.nextIntInclusive(rng, 2, 95);
        int bInt = placesB > 0 ? RecipeHelper.nextIntInclusive(rng, 2, 45) : RecipeHelper.nextIntInclusive(rng, 2, 12);
        BigDecimal a = BigDecimal.valueOf(aInt, placesA);
        BigDecimal b = BigDecimal.valueOf(bInt, placesB);
        BigDecimal res = a.multiply(b);
        String expr = ExactMath.formatDecimal(a) + " × " + ExactMath.formatDecimal(b);
        return formatDecimalOrBlank(expr, res, hasKeypad, "DEC_MUL:" + expr, 6.7, "DECIMAL_MUL");
    }

    private DraftQuestion generateDecimalDiv(Random rng, boolean hasKeypad) {
        if (!hasKeypad && rng.nextInt(3) == 0) {
            // Exact integer quotient with decimal operands: e.g. 4.5 / 0.5 = 9
            int[] decDivisors = {2, 4, 5, 6, 8, 12, 15, 25}; // tenths
            BigDecimal divisor = BigDecimal.valueOf(decDivisors[rng.nextInt(decDivisors.length)], 1);
            int quotient = RecipeHelper.nextIntInclusive(rng, 2, 30);
            BigDecimal dividend = divisor.multiply(BigDecimal.valueOf(quotient));
            String expr = ExactMath.formatDecimal(dividend) + " ÷ " + ExactMath.formatDecimal(divisor);
            String qStr = String.valueOf(quotient);
            return new DraftQuestion(
                    expr + " = {BANK}",
                    qStr,
                    AnswerSpec.integer(3),
                    "DEC_DIV_INT:" + expr,
                    6.8,
                    "DECIMAL_DIV"
            );
        }

        int[] validDivisors = {2, 4, 5, 8, 10, 20, 25};
        int divisor = validDivisors[rng.nextInt(validDivisors.length)];
        int qInt = RecipeHelper.nextIntInclusive(rng, 1, 95);
        int places = rng.nextBoolean() ? 1 : 2;
        BigDecimal quotient = BigDecimal.valueOf(qInt, places);
        BigDecimal dividend = quotient.multiply(BigDecimal.valueOf(divisor));
        String expr = ExactMath.formatDecimal(dividend) + " ÷ " + divisor;
        return formatDecimalOrBlank(expr, quotient, hasKeypad, "DEC_DIV:" + expr, 6.9, "DECIMAL_DIV");
    }

    private DraftQuestion generatePiAndSquares(Random rng, boolean hasKeypad) {
        boolean squareMode = rng.nextInt(3) == 0;
        if (squareMode) {
            int base = SQUARE_BASES[rng.nextInt(SQUARE_BASES.length)];
            int n = base * base;
            BigDecimal res = PI.multiply(BigDecimal.valueOf(n));
            String expr = "3.14 × " + base + "²";
            return formatDecimalOrBlank(expr, res, hasKeypad, "PI_SQ:" + base, 7.2, "PI_SQUARES");
        }

        int mult = PI_MULTIPLIERS[rng.nextInt(PI_MULTIPLIERS.length)];
        BigDecimal res = PI.multiply(BigDecimal.valueOf(mult));
        String expr = "3.14 × " + mult;
        return formatDecimalOrBlank(expr, res, hasKeypad, "PI_MUL:" + mult, 7.0, "PI_SQUARES");
    }

    private DraftQuestion formatDecimalOrBlank(String expr, BigDecimal result, boolean hasKeypad,
                                               String canonicalKey, double diff, String skillTag) {
        String plain = ExactMath.formatDecimal(result);
        if (!plain.contains(".")) {
            // Pure integer answer (e.g. 3.14 x 100 = 314)
            return new DraftQuestion(
                    expr + " = {BANK}",
                    plain,
                    AnswerSpec.integer(4),
                    canonicalKey,
                    diff,
                    skillTag
            );
        }

        if (hasKeypad) {
            return new DraftQuestion(
                    expr + " = {BANK}",
                    plain,
                    AnswerSpec.decimal(8),
                    canonicalKey,
                    diff,
                    skillTag
            );
        }

        // HANDWRITING_17 mode: mask a single digit position inside the formatted decimal result
        List<Integer> digitIndices = new ArrayList<>();
        int dotIdx = plain.indexOf('.');
        for (int i = 0; i < plain.length(); i++) {
            if (Character.isDigit(plain.charAt(i))) {
                // Prefer post-decimal digits for mental decimal precision check
                if (i > dotIdx || plain.length() <= 3) {
                    digitIndices.add(i);
                }
            }
        }
        int targetIdx = digitIndices.isEmpty()
                ? plain.length() - 1
                : digitIndices.get(Math.abs(canonicalKey.hashCode()) % digitIndices.size());
        String digitAnswer = String.valueOf(plain.charAt(targetIdx));
        String maskedResult = plain.substring(0, targetIdx) + "{BANK}" + plain.substring(targetIdx + 1);
        return new DraftQuestion(
                expr + " = " + maskedResult,
                digitAnswer,
                AnswerSpec.fixedDigitBlank(1),
                canonicalKey + ":pos" + targetIdx,
                diff,
                skillTag
        );
    }
}
