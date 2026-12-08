package com.mathbattle.domain.rating;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Glicko2CalculatorTest {

    @Test
    void matchesMarkGlickmanWorkedExamplePage4() {
        // Mark Glickman paper (p. 4): player rating=1500, RD=200, vol=0.06, tau=0.5
        // Three opponents in 1 rating period: (1400,30,1.0), (1550,100,0.0), (1700,300,0.0)
        // Expected: R' = 1464.06, RD' = 151.52, sigma' = 0.05999
        var player = new Glicko2Calculator.PlayerState(1500.0, 200.0, 0.06);
        var outcomes = List.of(
                new Glicko2Calculator.OpponentOutcome(1400.0, 30.0, 1.0),
                new Glicko2Calculator.OpponentOutcome(1550.0, 100.0, 0.0),
                new Glicko2Calculator.OpponentOutcome(1700.0, 300.0, 0.0)
        );

        var updated = Glicko2Calculator.updateForPeriod(player, outcomes, 1.0, 0.5);
        assertEquals(1464.06, updated.newRating(), 0.05);
        assertEquals(151.52, updated.newRd(), 0.05);
        assertEquals(0.05999, updated.newVol(), 0.0001);
    }

    @Test
    void productionSingleOpponentContinuousTimeBehavior() {
        var p1 = new Glicko2Calculator.PlayerState(1500.0, 350.0, 0.06);
        var p2 = new Glicko2Calculator.PlayerState(1500.0, 350.0, 0.06);
        long now = 1_700_000_000_000L;

        // First match: winner gains rating, loser drops symmetrically, RD shrinks
        var winUpdate = Glicko2Calculator.updateSingleMatch(p1, p2, 1.0, now, null);
        var loseUpdate = Glicko2Calculator.updateSingleMatch(p2, p1, 0.0, now, null);
        assertTrue(winUpdate.ratingDelta() > 100.0);
        assertEquals(winUpdate.ratingDelta(), -loseUpdate.ratingDelta(), 0.01);
        assertTrue(winUpdate.newRd() < 350.0);

        // Draw between equal players yields 0 rating delta, RD still tightens
        var drawUpdate = Glicko2Calculator.updateSingleMatch(p1, p2, 0.5, now, now - 60_000L);
        assertEquals(0.0, drawUpdate.ratingDelta(), 1e-6);
        assertTrue(drawUpdate.newRd() < 350.0);

        // Burst back-to-back game (deltaP ~ 0) must NOT double-count a full inactivity period
        var established = new Glicko2Calculator.PlayerState(1600.0, 60.0, 0.06);
        var burstUpdate = Glicko2Calculator.updateSingleMatch(established, p2, 0.5, now, now);
        var idle30Days = Glicko2Calculator.updateSingleMatch(established, p2, 0.5, now + 30L * 86_400_000L, now);
        assertTrue(idle30Days.newRd() > burstUpdate.newRd(), "30-day inactivity must increase pre-match RD");
    }
}
