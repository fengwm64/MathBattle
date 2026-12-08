package com.mathbattle.domain.question;

import com.mathbattle.domain.user.ClientCapability;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * Generates deterministic, deduplicated, validated question sequences from a private seed.
 */
public final class QuestionSetAssembler {
    private final QuestionRecipeRegistry registry;

    public QuestionSetAssembler(QuestionRecipeRegistry registry) {
        this.registry = registry;
    }

    public List<GeneratedQuestion> assemble(ModeSpec mode, int count, long seed, Set<ClientCapability> clientCapabilities) {
        Random rng = new Random(seed ^ (mode.modeId() * 0x9E3779B97F4A7C15L));
        QuestionRecipe recipe = registry.get(mode.recipeCode());

        List<GeneratedQuestion> result = new ArrayList<>(count);
        Set<String> usedKeys = new HashSet<>();
        int maxAttemptsPerSlot = 40;

        for (int i = 0; i < count; i++) {
            GeneratedQuestion chosen = null;
            QuestionRecipe.DraftQuestion fallback = null;

            for (int attempt = 0; attempt < maxAttemptsPerSlot; attempt++) {
                QuestionRecipe.DraftQuestion draft = recipe.generate(mode, rng, i, count, clientCapabilities);
                fallback = draft;
                if (usedKeys.add(draft.canonicalKey())) {
                    chosen = finalizeAndValidate(i + 1, mode, draft, clientCapabilities);
                    break;
                }
            }

            if (chosen == null) {
                // Bounded exhaustion fallback for ultra-small finite modes (e.g. Mode 5 within-5 comparison)
                chosen = finalizeAndValidate(i + 1, mode, fallback, clientCapabilities);
            }
            result.add(chosen);
        }

        return result;
    }

    private GeneratedQuestion finalizeAndValidate(int questionIndex, ModeSpec mode,
                                                    QuestionRecipe.DraftQuestion draft,
                                                    Set<ClientCapability> clientCapabilities) {
        String fingerprint = ExactMath.sha256Hex(mode.modeId() + "|" + draft.canonicalKey());
        GeneratedQuestion question = new GeneratedQuestion(
                questionIndex,
                mode.modeId(),
                draft.prompt(),
                draft.correctAnswer(),
                draft.answerSpec(),
                fingerprint,
                draft.difficultyScore(),
                draft.skillTag()
        );
        HandwritingCapabilityValidator.validate(mode, question, clientCapabilities);
        return question;
    }
}
