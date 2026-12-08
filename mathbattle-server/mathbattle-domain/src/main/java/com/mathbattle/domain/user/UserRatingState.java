package com.mathbattle.domain.user;

public record UserRatingState(
        long userId,
        double rating,
        double ratingRd,
        double ratingVol,
        Long lastRankedAtEpochMs,
        long ratingRevision,
        int totalGames,
        int winGames
) {
    public static final double INITIAL_RATING = 1500.0;
    public static final double INITIAL_RD = 350.0;
    public static final double INITIAL_VOL = 0.06;

    public double winRatePercent() {
        if (totalGames <= 0) {
            return 0.0;
        }
        return Math.round((winGames * 1000.0) / totalGames) / 10.0;
    }
}
