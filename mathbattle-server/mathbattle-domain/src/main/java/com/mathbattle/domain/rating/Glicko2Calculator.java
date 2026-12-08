package com.mathbattle.domain.rating;

import java.util.List;

/**
 * Pure Java Glicko-2 implementation verified against Mark Glickman's specification (tau = 0.5).
 * Supports both multi-opponent rating-period evaluation (elapsedPeriods = 1.0)
 * and continuous-time single-match updates (1 period = 86,400,000 ms).
 */
public final class Glicko2Calculator {
    public static final double GLICKO2_SCALE = 173.7178;
    public static final double INITIAL_RATING = 1500.0;
    public static final double INITIAL_RD = 350.0;
    public static final double INITIAL_VOL = 0.06;
    public static final double DEFAULT_TAU = 0.5;
    public static final double PERIOD_MILLIS = 86_400_000.0;
    private static final double EPSILON = 1e-6;
    private static final double MAX_PHI = INITIAL_RD / GLICKO2_SCALE;

    private Glicko2Calculator() {
    }

    public record PlayerState(double rating, double rd, double vol) {
    }

    public record OpponentOutcome(double opponentRating, double opponentRd, double score) {
    }

    public record RatingUpdate(double newRating, double newRd, double newVol, double ratingDelta) {
    }

    public static RatingUpdate updateSingleMatch(
            PlayerState player,
            PlayerState opponent,
            double score,
            long finishedAtEpochMs,
            Long lastRankedAtEpochMs
    ) {
        double elapsedPeriods = lastRankedAtEpochMs == null
                ? 0.0
                : Math.max(0.0, (finishedAtEpochMs - lastRankedAtEpochMs) / PERIOD_MILLIS);
        return updateForPeriod(
                player,
                List.of(new OpponentOutcome(opponent.rating(), opponent.rd(), score)),
                elapsedPeriods,
                DEFAULT_TAU
        );
    }

    public static RatingUpdate updateForPeriod(
            PlayerState player,
            List<OpponentOutcome> outcomes,
            double elapsedPeriods
    ) {
        return updateForPeriod(player, outcomes, elapsedPeriods, DEFAULT_TAU);
    }

    public static RatingUpdate updateForPeriod(
            PlayerState player,
            List<OpponentOutcome> outcomes,
            double elapsedPeriods,
            double tau
    ) {
        double mu = (player.rating() - INITIAL_RATING) / GLICKO2_SCALE;
        double phi = player.rd() / GLICKO2_SCALE;
        double sigma = player.vol();

        if (outcomes == null || outcomes.isEmpty()) {
            double phiStar = Math.min(MAX_PHI, Math.sqrt(phi * phi + sigma * sigma * Math.max(0.0, elapsedPeriods)));
            double newRd = phiStar * GLICKO2_SCALE;
            return new RatingUpdate(player.rating(), newRd, sigma, 0.0);
        }

        double vInv = 0.0;
        double deltaSum = 0.0;
        for (OpponentOutcome o : outcomes) {
            double muJ = (o.opponentRating() - INITIAL_RATING) / GLICKO2_SCALE;
            double phiJ = o.opponentRd() / GLICKO2_SCALE;
            double gPhiJ = g(phiJ);
            double eVal = e(mu, muJ, gPhiJ);
            vInv += gPhiJ * gPhiJ * eVal * (1.0 - eVal);
            deltaSum += gPhiJ * (o.score() - eVal);
        }

        double v = 1.0 / vInv;
        double delta = v * deltaSum;

        // Step 5: Illinois root-finding for new volatility sigma'
        double a = Math.log(sigma * sigma);
        double phiSq = phi * phi;
        double deltaSq = delta * delta;

        double A = a;
        double B;
        if (deltaSq > phiSq + v) {
            B = Math.log(deltaSq - phiSq - v);
        } else {
            int k = 1;
            while (f(a - k * tau, deltaSq, phiSq, v, a, tau) < 0) {
                k++;
            }
            B = a - k * tau;
        }

        double fA = f(A, deltaSq, phiSq, v, a, tau);
        double fB = f(B, deltaSq, phiSq, v, a, tau);

        while (Math.abs(B - A) > EPSILON) {
            double C = A + ((A - B) * fA) / (fB - fA);
            double fC = f(C, deltaSq, phiSq, v, a, tau);
            if (fC * fB <= 0) {
                A = B;
                fA = fB;
            } else {
                fA = fA / 2.0;
            }
            B = C;
            fB = fC;
        }

        double newSigma = Math.exp(A / 2.0);

        // Step 6: Scaled continuous-time pre-rating RD update
        double phiStar = Math.min(MAX_PHI, Math.sqrt(phiSq + (newSigma * newSigma) * Math.max(0.0, elapsedPeriods)));

        // Step 7: Posterior phi' and mu'
        double newPhi = 1.0 / Math.sqrt((1.0 / (phiStar * phiStar)) + (1.0 / v));
        double newMu = mu + (newPhi * newPhi) * deltaSum;

        // Step 8: Back to display rating scale
        double newRating = GLICKO2_SCALE * newMu + INITIAL_RATING;
        double newRd = GLICKO2_SCALE * newPhi;
        return new RatingUpdate(newRating, newRd, newSigma, newRating - player.rating());
    }

    private static double g(double phi) {
        return 1.0 / Math.sqrt(1.0 + (3.0 * phi * phi) / (Math.PI * Math.PI));
    }

    private static double e(double mu, double muJ, double gPhiJ) {
        return 1.0 / (1.0 + Math.exp(-gPhiJ * (mu - muJ)));
    }

    private static double f(double x, double deltaSq, double phiSq, double v, double a, double tau) {
        double ex = Math.exp(x);
        double denom = phiSq + v + ex;
        double left = (ex * (deltaSq - phiSq - v - ex)) / (2.0 * denom * denom);
        double right = (x - a) / (tau * tau);
        return left - right;
    }
}
