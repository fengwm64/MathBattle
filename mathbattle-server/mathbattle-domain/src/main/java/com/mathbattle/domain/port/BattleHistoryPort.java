package com.mathbattle.domain.port;

import java.time.Instant;
import java.util.List;

public interface BattleHistoryPort {

    record HistoryItem(
            long battleId,
            String battleType,
            String modeName,
            long opponentId,
            String opponentUsername,
            String opponentAvatarUrl,
            int userScore,
            int opponentScore,
            String result, // WIN, LOSE, DRAW, NO_CONTEST
            double ratingDelta,
            Instant finishedAt
    ) {
    }

    record HistoryPage(List<HistoryItem> items, long total, int page, int pageSize, int totalPages) {
    }

    HistoryPage findUserHistory(long userId, int page, int pageSize);
}
