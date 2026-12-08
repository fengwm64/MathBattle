package com.mathbattle.domain.battle;

import java.util.ArrayList;
import java.util.List;

public record RoomPlayerState(
        long userId,
        String username,
        String avatarUrl,
        double rating,
        String ticketId,
        String boundSessionGen,
        boolean ready,
        int currentQuestionIndex,
        int score,
        int combo,
        long totalTimeMs,
        long questionShownAtMs,
        boolean connected,
        long presenceExpiryMs,
        long disconnectDeadlineMs,
        long cooldownUntilMs,
        int recentWrongCount,
        long recentWrongWindowStartMs,
        List<PlayerAnswerRecord> answers
) {
    public RoomPlayerState {
        answers = answers == null ? List.of() : List.copyOf(answers);
    }

    public RoomPlayerState withReady(boolean newReady) {
        return new RoomPlayerState(userId, username, avatarUrl, rating, ticketId, boundSessionGen,
                newReady, currentQuestionIndex, score, combo, totalTimeMs, questionShownAtMs,
                connected, presenceExpiryMs, disconnectDeadlineMs, cooldownUntilMs,
                recentWrongCount, recentWrongWindowStartMs, answers);
    }

    public RoomPlayerState withConnection(String newSessionGen, boolean newConnected,
                                          long newPresenceExpiryMs, long newDisconnectDeadlineMs) {
        return new RoomPlayerState(userId, username, avatarUrl, rating, ticketId, newSessionGen,
                ready, currentQuestionIndex, score, combo, totalTimeMs, questionShownAtMs,
                newConnected, newPresenceExpiryMs, newDisconnectDeadlineMs, cooldownUntilMs,
                recentWrongCount, recentWrongWindowStartMs, answers);
    }

    public RoomPlayerState withProgress(int newQuestionIndex, int newScore, int newCombo,
                                        long newTotalTimeMs, long newQuestionShownAtMs,
                                        long newCooldownUntilMs, int newWrongCount,
                                        long newWrongWindowStartMs, List<PlayerAnswerRecord> newAnswers) {
        return new RoomPlayerState(userId, username, avatarUrl, rating, ticketId, boundSessionGen,
                ready, newQuestionIndex, newScore, newCombo, newTotalTimeMs, newQuestionShownAtMs,
                connected, presenceExpiryMs, disconnectDeadlineMs, newCooldownUntilMs,
                newWrongCount, newWrongWindowStartMs, newAnswers);
    }

    public List<PlayerAnswerRecord> upsertedAnswers(PlayerAnswerRecord rec) {
        List<PlayerAnswerRecord> next = new ArrayList<>(answers.size() + 1);
        boolean replaced = false;
        for (PlayerAnswerRecord existing : answers) {
            if (existing.questionIndex() == rec.questionIndex()) {
                next.add(rec);
                replaced = true;
            } else {
                next.add(existing);
            }
        }
        if (!replaced) {
            next.add(rec);
        }
        return List.copyOf(next);
    }
}
