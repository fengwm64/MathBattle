package com.mathbattle.protocol.event;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

import java.util.List;

public record BattleConfirmedEvent(
        String eventId,
        @JsonSerialize(using = ToStringSerializer.class) Long battleId,
        @JsonSerialize(using = ToStringSerializer.class) Long runtimeGeneration,
        boolean rated,
        String finishReason,
        long confirmedAtMs,
        @JsonSerialize(using = ToStringSerializer.class) Long p1UserId,
        double p1Rating,
        String p1RatingRevision,
        @JsonSerialize(using = ToStringSerializer.class) Long p2UserId,
        double p2Rating,
        String p2RatingRevision,
        List<PlayerTelemetry> telemetry
) {
    public record PlayerTelemetry(
            @JsonSerialize(using = ToStringSerializer.class) Long userId,
            @JsonSerialize(using = ToStringSerializer.class) Long opponentId,
            int minHumanMs,
            List<Integer> solvedResponseTimesMs
    ) {
    }
}
