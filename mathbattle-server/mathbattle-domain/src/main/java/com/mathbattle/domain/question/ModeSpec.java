package com.mathbattle.domain.question;

import com.mathbattle.domain.user.ClientCapability;

import java.util.Map;
import java.util.Set;

public record ModeSpec(
        int modeId,
        String modeName,
        String description,
        int difficulty,
        Set<AnswerFormat> allowedFormats,
        Set<ClientCapability> requiredCapabilities,
        String recipeCode,
        Map<String, Object> recipeParams,
        int minHumanMs,
        int defaultQuestionCount,
        boolean enabled
) {
}
