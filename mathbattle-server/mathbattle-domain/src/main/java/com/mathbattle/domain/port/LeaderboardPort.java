package com.mathbattle.domain.port;

import java.time.Instant;
import java.util.List;

public interface LeaderboardPort {

    record UserRankSummary(long rank, long totalPlayers, double percentile, int starLevel) {
    }

    record LeaderboardEntry(long rank, long userId, String username, String avatarUrl, double rating, long winGames, int totalGames) {
    }

    UserRankSummary getUserRank(long userId);

    List<LeaderboardEntry> getTopGlobal(int limit);

    void upsertIfNewer(long userId, double rating, long ratingRevision, Instant lastRankedAt);

    boolean isReady();
}
