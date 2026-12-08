package com.mathbattle.domain.errorbook;

import java.util.List;

public interface WeaknessAdvisorPort {
    PracticePrescription prescribe(long userId, Integer requestedModeId, List<ErrorbookItem> unmasteredItems);
}
