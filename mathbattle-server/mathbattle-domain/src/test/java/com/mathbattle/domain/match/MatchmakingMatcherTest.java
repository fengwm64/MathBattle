package com.mathbattle.domain.match;

import com.mathbattle.domain.user.ClientCapability;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class MatchmakingMatcherTest {

    @Test
    void expansionHalfWidthIsMonotonicAndCappedAt500() {
        double prev = 0.0;
        for (int sec = 0; sec <= 20; sec++) {
            double w = MatchmakingMatcher.expansionHalfWidth(sec, 350.0);
            assertTrue(w >= prev);
            assertTrue(w <= 500.0);
            prev = w;
        }
        assertEquals(100.0, MatchmakingMatcher.expansionHalfWidth(0.0, 200.0), 1e-6);
        assertEquals(137.5, MatchmakingMatcher.expansionHalfWidth(0.0, 350.0), 1e-6);
        assertEquals(500.0, MatchmakingMatcher.expansionHalfWidth(15.0, 350.0), 1e-6);
    }

    @Test
    void avoidsRecentOpponentBeforeTwoSecondsAndRelaxesAfter() {
        MatchmakingMatcher matcher = new MatchmakingMatcher();
        long now = 100_000L;
        MatchTicket t1 = new MatchTicket(101L, "t1", 1, 1500.0, 350.0, now - 1_000, "s1", "1",
                Set.of(ClientCapability.HANDWRITING_17));
        MatchTicket t2 = new MatchTicket(102L, "t2", 1, 1520.0, 350.0, now - 1_000, "s2", "1",
                Set.of(ClientCapability.HANDWRITING_17));

        Map<Long, Set<Long>> recent = Map.of(101L, Set.of(102L));
        // Both waited 1s (< 2s) -> avoid pairing
        assertTrue(matcher.matchBatch(List.of(t1, t2), now, recent).isEmpty());

        // Advance clock by 1.5s (2.5s wait >= 2s) -> pair allowed
        List<MatchDecision> relaxed = matcher.matchBatch(List.of(t1, t2), now + 1_500, recent);
        assertEquals(1, relaxed.size());
        assertInstanceOf(MatchDecision.PvpPair.class, relaxed.get(0));
    }

    @Test
    void unmatchedTicketTriggersBotFallbackAfterFourSeconds() {
        MatchmakingMatcher matcher = new MatchmakingMatcher();
        long now = 200_000L;
        MatchTicket t1 = new MatchTicket(101L, "t1", 1, 1500.0, 350.0, now - 3_999, "s1", "1",
                Set.of(ClientCapability.HANDWRITING_17));
        assertTrue(matcher.matchBatch(List.of(t1), now, Map.of()).isEmpty());

        List<MatchDecision> decisions = matcher.matchBatch(List.of(t1), now + 1, Map.of());
        assertEquals(1, decisions.size());
        MatchDecision.BotFallback bot = assertInstanceOf(MatchDecision.BotFallback.class, decisions.get(0));
        assertEquals(101L, bot.p1().userId());
    }
}
