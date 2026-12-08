package com.mathbattle.domain.match;

public sealed interface MatchDecision permits MatchDecision.PvpPair, MatchDecision.BotFallback {

    record PvpPair(MatchTicket p1, MatchTicket p2) implements MatchDecision {
    }

    record BotFallback(MatchTicket p1) implements MatchDecision {
    }
}
