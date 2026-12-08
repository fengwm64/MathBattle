package com.mathbattle.domain.battle;

import com.mathbattle.domain.question.GeneratedQuestion;

import java.util.List;
import java.util.Map;

public record RoomSnapshot(
        long battleId,
        String attemptId,
        long runtimeGeneration,
        String roomVersion,
        boolean rated,
        BattleType battleType,
        Integer playlistId,
        Integer modeId,
        RoomPhase phase,
        boolean admitted,
        FinishReason finishReason,
        Long winnerId,
        RoomPlayerState p1,
        RoomPlayerState p2,
        List<GeneratedQuestion> questions,
        long readyDeadlineMs,
        long countdownEndMs,
        long matchStartMs,
        long matchDeadlineMs,
        long botNextActionMs,
        long botSeed,
        long finishedAtMs,
        long timerEpisode,
        Map<String, String> activeTimerMembers
) {
    public RoomSnapshot {
        questions = questions == null ? List.of() : List.copyOf(questions);
        activeTimerMembers = activeTimerMembers == null ? Map.of() : Map.copyOf(activeTimerMembers);
    }

    public boolean isParticipant(long userId) {
        return p1.userId() == userId || (p2.userId() == userId && userId != 0L);
    }

    public boolean isP1(long userId) {
        return p1.userId() == userId;
    }

    public RoomPlayerState player(long userId) {
        if (p1.userId() == userId) return p1;
        if (p2.userId() == userId) return p2;
        throw new IllegalArgumentException("User " + userId + " is not in battle " + battleId);
    }
}
