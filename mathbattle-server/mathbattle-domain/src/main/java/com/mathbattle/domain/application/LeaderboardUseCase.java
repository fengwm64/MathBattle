package com.mathbattle.domain.application;

import com.mathbattle.domain.port.LeaderboardPort;

import java.util.List;

public final class LeaderboardUseCase {
    private final LeaderboardPort leaderboard;

    public LeaderboardUseCase(LeaderboardPort leaderboard) {
        this.leaderboard = leaderboard;
    }

    public record LeaderboardView(boolean ready, List<LeaderboardPort.LeaderboardEntry> entries,
                                  LeaderboardPort.UserRankSummary myRank) {
    }

    public LeaderboardView getGlobalLeaderboard(long userId, int limit) {
        int safeLimit = Math.min(100, Math.max(1, limit));
        boolean ready = leaderboard.isReady();
        List<LeaderboardPort.LeaderboardEntry> top = leaderboard.getTopGlobal(safeLimit);
        LeaderboardPort.UserRankSummary mine = leaderboard.getUserRank(userId);
        return new LeaderboardView(ready, top, mine);
    }
}
