package com.mathbattle.domain.question;

import com.mathbattle.domain.common.DomainException;
import com.mathbattle.domain.common.ErrorCode;
import com.mathbattle.domain.question.recipes.AddSubRecipe;
import com.mathbattle.domain.question.recipes.ComparisonRecipe;
import com.mathbattle.domain.question.recipes.DecimalAndPiRecipe;
import com.mathbattle.domain.question.recipes.FractionRecipe;
import com.mathbattle.domain.question.recipes.LargeNumberRecipe;
import com.mathbattle.domain.question.recipes.MixedAstRecipe;
import com.mathbattle.domain.question.recipes.MulDivRecipe;
import com.mathbattle.domain.question.recipes.PercentageRecipe;

import java.util.Map;

public final class QuestionRecipeRegistry {
    private final Map<String, QuestionRecipe> recipes;

    public QuestionRecipeRegistry() {
        this.recipes = Map.of(
                "COMPARISON", new ComparisonRecipe(),
                "ADD_SUB", new AddSubRecipe(),
                "MUL_DIV", new MulDivRecipe(),
                "MIXED_AST", new MixedAstRecipe(),
                "LARGE_NUMBER", new LargeNumberRecipe(),
                "FRACTION", new FractionRecipe(),
                "DECIMAL_PI", new DecimalAndPiRecipe(),
                "PERCENTAGE", new PercentageRecipe()
        );
    }

    public QuestionRecipe get(String recipeCode) {
        QuestionRecipe recipe = recipes.get(recipeCode);
        if (recipe == null) {
            throw new DomainException(ErrorCode.INTERNAL_ERROR, "Unknown recipe code: " + recipeCode);
        }
        return recipe;
    }

    public boolean supports(String recipeCode) {
        return recipes.containsKey(recipeCode);
    }
}
