package com.mathbattle.domain.question;

import com.mathbattle.domain.user.ClientCapability;

import java.util.Random;
import java.util.Set;

public interface QuestionRecipe {

    record DraftQuestion(
            String prompt,
            String correctAnswer,
            AnswerSpec answerSpec,
            String canonicalKey,
            double difficultyScore,
            String skillTag
    ) {
    }

    DraftQuestion generate(ModeSpec mode, Random rng, int slotIndex, int totalSlots, Set<ClientCapability> clientCapabilities);
}
