package com.mathbattle.infra.persistence.adapter;

import com.mathbattle.domain.port.BattleHistoryPort;
import com.mathbattle.domain.port.ObjectStoragePort;
import com.mathbattle.domain.user.DefaultIdentityPolicy;
import com.mathbattle.infra.battle.BotPersonaNames;
import com.mathbattle.infra.persistence.UtcTime;
import com.mathbattle.infra.persistence.mapper.BattleRecordMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Repository
public class MyBatisBattleHistoryAdapter implements BattleHistoryPort {
    private final BattleRecordMapper battleMapper;
    private final ObjectStoragePort objectStorage;

    public MyBatisBattleHistoryAdapter(BattleRecordMapper battleMapper, ObjectStoragePort objectStorage) {
        this.battleMapper = battleMapper;
        this.objectStorage = objectStorage;
    }

    @Override
    public HistoryPage findUserHistory(long userId, int page, int pageSize) {
        long total = battleMapper.countUserHistory(userId);
        int offset = (page - 1) * pageSize;
        List<HistoryItem> items = battleMapper.findUserHistoryPage(userId, pageSize, offset)
                .stream()
                .map(row -> toHistoryItem(userId, row))
                .toList();
        int totalPages = total == 0 ? 0 : (int) ((total + pageSize - 1) / pageSize);
        return new HistoryPage(items, total, page, pageSize, totalPages);
    }

    private HistoryItem toHistoryItem(long userId, Map<String, Object> row) {
        long battleId = ((Number) row.get("id")).longValue();
        long p1 = ((Number) row.get("player1_id")).longValue();
        long p2 = ((Number) row.get("player2_id")).longValue();
        boolean isP1 = p1 == userId;

        long oppId = isP1 ? p2 : p1;
        int myScore = ((Number) row.get(isP1 ? "player1_score" : "player2_score")).intValue();
        int oppScore = ((Number) row.get(isP1 ? "player2_score" : "player1_score")).intValue();
        double ratingDelta = toDouble(row.get(isP1 ? "p1_rating_delta" : "p2_rating_delta"));

        String status = String.valueOf(row.get("status"));
        Long winnerId = row.get("winner_id") != null ? ((Number) row.get("winner_id")).longValue() : null;
        String result;
        if ("NO_CONTEST".equals(status) || "ABORTED".equals(status)) {
            result = status;
        } else if (winnerId == null) {
            result = "DRAW";
        } else {
            result = (winnerId == userId) ? "WIN" : "LOSE";
        }

        String battleType = String.valueOf(row.get("battle_type"));
        String modeName = row.get("playlist_name") != null
                ? String.valueOf(row.get("playlist_name"))
                : (row.get("mode_name") != null ? String.valueOf(row.get("mode_name")) : "快速对战");
        String oppName = oppId == 0L
                ? BotPersonaNames.forBattleId(battleId)
                : (row.get("opp_username") != null ? String.valueOf(row.get("opp_username")) : "玩家" + oppId);
        String oppAvatarKey = row.get("opp_avatar_key") != null ? String.valueOf(row.get("opp_avatar_key")) : "";
        String oppAvatarUrl = DefaultIdentityPolicy.resolveAvatarUrlOrSeed(
                oppAvatarKey, oppId == 0L ? battleId : oppId, objectStorage);

        Instant finishedAt = null;
        Object fa = row.get("finished_at");
        if (fa instanceof Timestamp ts) {
            finishedAt = ts.toInstant();
        } else if (fa instanceof LocalDateTime ldt) {
            finishedAt = UtcTime.fromUtcLocalDateTime(ldt);
        } else if (row.get("confirmed_at_ms") instanceof Number ms) {
            finishedAt = Instant.ofEpochMilli(ms.longValue());
        }

        return new HistoryItem(battleId, battleType, modeName, oppId, oppName, oppAvatarUrl,
                myScore, oppScore, result, ratingDelta, finishedAt);
    }

    private static double toDouble(Object o) {
        if (o instanceof BigDecimal bd) return bd.doubleValue();
        if (o instanceof Number n) return n.doubleValue();
        return 0.0;
    }
}
