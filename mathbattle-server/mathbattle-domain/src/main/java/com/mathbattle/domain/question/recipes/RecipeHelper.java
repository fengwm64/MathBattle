package com.mathbattle.domain.question.recipes;

import com.mathbattle.domain.question.ModeSpec;

import java.util.Map;
import java.util.Random;

final class RecipeHelper {
    private RecipeHelper() {
    }

    static int intParam(ModeSpec mode, String key, int defaultValue) {
        Map<String, Object> params = mode.recipeParams();
        if (params == null || !params.containsKey(key)) {
            return defaultValue;
        }
        Object v = params.get(key);
        if (v instanceof Number n) {
            return n.intValue();
        }
        return Integer.parseInt(String.valueOf(v));
    }

    static boolean boolParam(ModeSpec mode, String key, boolean defaultValue) {
        Map<String, Object> params = mode.recipeParams();
        if (params == null || !params.containsKey(key)) {
            return defaultValue;
        }
        Object v = params.get(key);
        if (v instanceof Boolean b) {
            return b;
        }
        return Boolean.parseBoolean(String.valueOf(v));
    }

    static int nextIntInclusive(Random rng, int min, int max) {
        if (min > max) {
            throw new IllegalArgumentException("min > max: " + min + " > " + max);
        }
        return min + rng.nextInt(max - min + 1);
    }

    static int gcd(int a, int b) {
        a = Math.abs(a);
        b = Math.abs(b);
        while (b != 0) {
            int t = a % b;
            a = b;
            b = t;
        }
        return a;
    }
}
