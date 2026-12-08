package com.mathbattle.domain.errorbook;

import java.util.List;

public record PracticePrescription(
        int recommendedModeId,
        int targetDifficultyOffset,
        List<String> focusSkillTags,
        String studyTip
) {
}
