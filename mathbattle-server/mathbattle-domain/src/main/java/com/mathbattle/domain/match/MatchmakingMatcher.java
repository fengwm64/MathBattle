package com.mathbattle.domain.match;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Monotonic symmetric rating expansion matchmaking + 8-second explicit AI bot fallback.
 */
public final class MatchmakingMatcher {

    public static final long BOT_FALLBACK_WAIT_MS = 8_000L;
    public static final double RECENT_OPPONENT_AVOID_SEC = 4.0;

    public static double expansionHalfWidth(double waitSec, double rd) {
        double clampedWait = Math.max(0.0, waitSec);
        double rdBonus = Math.min(100.0, Math.max(0.0, 0.25 * (rd - 200.0)));
        return Math.min(500.0, 100.0 + 50.0 * clampedWait + rdBonus);
    }

    public List<MatchDecision> matchBatch(
            List<MatchTicket> queued,
            long nowMs,
            Map<Long, Set<Long>> recentOpponents
    ) {
        if (queued == null || queued.isEmpty()) {
            return List.of();
        }
        List<MatchTicket> sorted = new ArrayList<>(queued);
        sorted.sort(Comparator.comparingLong(MatchTicket::enqueuedAtMs).thenComparingLong(MatchTicket::userId));

        Set<Long> matchedUsers = new HashSet<>();
        List<MatchDecision> decisions = new ArrayList<>();

        for (int i = 0; i < sorted.size(); i++) {
            MatchTicket a = sorted.get(i);
            if (!matchedUsers.add(a.userId())) {
                continue;
            }
            double waitA = Math.max(0.0, (nowMs - a.enqueuedAtMs()) / 1000.0);
            double widthA = expansionHalfWidth(waitA, a.rd());

            MatchTicket bestPartner = null;
            double bestDiff = Double.MAX_VALUE;
            Set<Long> aRecent = recentOpponents != null ? recentOpponents.getOrDefault(a.userId(), Set.of()) : Set.of();

            for (int j = i + 1; j < sorted.size(); j++) {
                MatchTicket b = sorted.get(j);
                if (matchedUsers.contains(b.userId()) || b.playlistId() != a.playlistId()) {
                    continue;
                }
                double waitB = Math.max(0.0, (nowMs - b.enqueuedAtMs()) / 1000.0);
                double widthB = expansionHalfWidth(waitB, b.rd());
                double maxAllowedDiff = 0.5 * (widthA + widthB);
                double diff = Math.abs(a.rating() - b.rating());
                if (diff > maxAllowedDiff) {
                    continue;
                }
                boolean recentPair = aRecent.contains(b.userId())
                        || (recentOpponents != null && recentOpponents.getOrDefault(b.userId(), Set.of()).contains(a.userId()));
                if (recentPair && waitA < RECENT_OPPONENT_AVOID_SEC && waitB < RECENT_OPPONENT_AVOID_SEC) {
                    continue;
                }
                if (diff < bestDiff) {
                    bestDiff = diff;
                    bestPartner = b;
                }
            }

            if (bestPartner != null) {
                matchedUsers.add(bestPartner.userId());
                decisions.add(new MatchDecision.PvpPair(a, bestPartner));
            } else if ((nowMs - a.enqueuedAtMs()) >= BOT_FALLBACK_WAIT_MS) {
                decisions.add(new MatchDecision.BotFallback(a));
            } else {
                // Keep in queue for next batch
                matchedUsers.remove(a.userId());
            }
        }
        return decisions;
    }
}
