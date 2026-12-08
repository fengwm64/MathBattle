package com.mathbattle.domain.errorbook;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Deterministic rule-based weakness advisor and spaced-repetition scheduler.
 * Serves as the zero-dependency launch implementation of WeaknessAdvisorPort.
 */
public final class RuleBasedWeaknessAdvisor implements WeaknessAdvisorPort {

    private static final int[] REVIEW_INTERVAL_HOURS = {6, 24, 72, 168, 360};

    public static Instant computeNextReviewAt(int masteryLevel, boolean answeredCorrectly, Instant now) {
        if (!answeredCorrectly) {
            return now.plus(1, ChronoUnit.HOURS);
        }
        int clamped = Math.max(0, Math.min(masteryLevel, REVIEW_INTERVAL_HOURS.length - 1));
        return now.plus(REVIEW_INTERVAL_HOURS[clamped], ChronoUnit.HOURS);
    }

    @Override
    public PracticePrescription prescribe(long userId, Integer requestedModeId, List<ErrorbookItem> unmasteredItems) {
        if (unmasteredItems == null || unmasteredItems.isEmpty()) {
            int mode = requestedModeId != null ? requestedModeId : 7;
            return new PracticePrescription(mode, 0, List.of("GENERAL"), "保持每日口算手感，建议挑战进阶模式！");
        }

        int focusMode = requestedModeId != null
                ? requestedModeId
                : unmasteredItems.stream()
                        .collect(Collectors.groupingBy(ErrorbookItem::modeId, Collectors.summingInt(ErrorbookItem::errorCount)))
                        .entrySet().stream()
                        .max(Map.Entry.comparingByValue())
                        .map(Map.Entry::getKey)
                        .orElse(unmasteredItems.get(0).modeId());

        String focusModeName = unmasteredItems.stream()
                .filter(i -> i.modeId() == focusMode && i.modeName() != null)
                .map(ErrorbookItem::modeName)
                .findFirst()
                .orElse("重点题型");

        List<String> tags = unmasteredItems.stream()
                .sorted(Comparator.comparingInt(ErrorbookItem::errorCount).reversed())
                .map(i -> i.modeName() != null ? i.modeName() : ("模式" + i.modeId()))
                .distinct()
                .limit(3)
                .toList();

        return new PracticePrescription(
                focusMode,
                0,
                tags,
                "优先复习「" + focusModeName + "」高频错题，注意进退位与约分检查。"
        );
    }
}
