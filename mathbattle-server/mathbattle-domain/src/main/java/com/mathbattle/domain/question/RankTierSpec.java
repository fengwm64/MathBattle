package com.mathbattle.domain.question;

import java.util.List;

public record RankTierSpec(
        int tierId,
        String tierCode,
        String tierName,
        double minRating,
        int sortOrder,
        List<ModeSpec> modes
) {
}
