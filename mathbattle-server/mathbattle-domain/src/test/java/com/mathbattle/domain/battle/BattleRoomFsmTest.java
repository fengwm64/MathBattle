package com.mathbattle.domain.battle;

import com.mathbattle.domain.question.AnswerSpec;
import com.mathbattle.domain.question.GeneratedQuestion;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BattleRoomFsmTest {

    private static List<GeneratedQuestion> sampleQuestions(int count) {
        return java.util.stream.IntStream.rangeClosed(1, count)
                .mapToObj(i -> new GeneratedQuestion(
                        i, 11, i + " * 2 =", String.valueOf(i * 2),
                        AnswerSpec.integer(3), "fp-" + i, 1.0, "MUL"
                ))
                .toList();
    }

    private static RoomSnapshot playingPvpRoom(long startMs) {
        RoomPlayerState p1 = new RoomPlayerState(
                10001L, "P1", "", 1500.0, "t1", "s1",
                false, 1, 0, 0, 0L, 0L, true, 0L, 0L, 0L, 0, 0L, List.of()
        );
        RoomPlayerState p2 = new RoomPlayerState(
                10002L, "P2", "", 1500.0, "t2", "s2",
                false, 1, 0, 0, 0L, 0L, true, 0L, 0L, 0L, 0, 0L, List.of()
        );
        RoomSnapshot s0 = BattleRoomFsm.createInitial(
                1L, "attempt-1", 2L, true, BattleType.RANKED_PVP, 1, 11,
                p1, p2, sampleQuestions(2), startMs, 42L
        );
        var o1 = BattleRoomFsm.apply(s0, new BattleRoomFsm.RoomCommand.MarkReady(10001L, "s1"), startMs + 100);
        var o2 = BattleRoomFsm.apply(o1.nextState(), new BattleRoomFsm.RoomCommand.MarkReady(10002L, "s2"), startMs + 200);
        var o3 = BattleRoomFsm.apply(o2.nextState(),
                new BattleRoomFsm.RoomCommand.TimerTick(TimerType.COUNTDOWN_END, "1:COUNTDOWN_END:2"),
                startMs + 200 + BattleRoomFsm.COUNTDOWN_MS);
        assertEquals(RoomPhase.PLAYING, o3.nextState().phase());
        return o3.nextState();
    }

    @Test
    void exactMatchDeadlineBeatsSimultaneousDisconnectAndTieDraws() {
        long t0 = 1_000_000L;
        RoomSnapshot playing = playingPvpRoom(t0);
        long matchDeadline = playing.matchDeadlineMs();

        // Give P1 a disconnect grace anchored cleanly on matchDeadline (disconnect at matchDeadline - 15_000)
        long discTime = matchDeadline - BattleRoomFsm.DISCONNECT_GRACE_MS;
        var disc = BattleRoomFsm.apply(playing, new BattleRoomFsm.RoomCommand.Disconnect(10001L, "s1"), discTime);
        assertEquals(matchDeadline, disc.nextState().p1().disconnectDeadlineMs());

        // At t == matchDeadline, MATCH_TIMEOUT wins over simultaneous DISCONNECT_TIMEOUT (score 0 vs 0 -> DRAW)
        var end = BattleRoomFsm.apply(disc.nextState(),
                new BattleRoomFsm.RoomCommand.TimerTick(TimerType.MATCH_TIMEOUT, "tick"), matchDeadline);
        assertTrue(end.stateChanged());
        assertEquals(RoomPhase.SETTLING, end.nextState().phase());
        assertEquals(FinishReason.TIME_UP, end.nextState().finishReason());
        assertNull(end.nextState().winnerId());
    }

    @Test
    void dualDisconnectEarlierDeadlineLosesAndEqualTieUsesScore() {
        long t0 = 2_000_000L;
        RoomSnapshot playing = playingPvpRoom(t0);

        // P2 answers Q1 right (+1 score) before disconnecting
        var p2Score = BattleRoomFsm.apply(playing,
                new BattleRoomFsm.RoomCommand.SubmitAnswer(10002L, "s2", "a1", 1, "2"), t0 + 4000);
        assertTrue(p2Score.answerResult().correct());

        // Case A: P1 disconnects at t0+5000 (grace ends t0+20000), P2 disconnects at t0+6000 (grace ends t0+21000)
        var d1 = BattleRoomFsm.apply(p2Score.nextState(), new BattleRoomFsm.RoomCommand.Disconnect(10001L, "s1"), t0 + 5000);
        var d2 = BattleRoomFsm.apply(d1.nextState(), new BattleRoomFsm.RoomCommand.Disconnect(10002L, "s2"), t0 + 6000);
        var resA = BattleRoomFsm.apply(d2.nextState(),
                new BattleRoomFsm.RoomCommand.TimerTick(TimerType.DISCONNECT_TIMEOUT_P1, "m"), t0 + 25_000);
        assertEquals(FinishReason.DISCONNECT_TIMEOUT, resA.nextState().finishReason());
        assertEquals(10002L, resA.nextState().winnerId());

        // Case B: P1 and P2 both disconnect on the exact same millisecond -> higher score (P2) wins
        var same1 = BattleRoomFsm.apply(p2Score.nextState(), new BattleRoomFsm.RoomCommand.Disconnect(10001L, "s1"), t0 + 5000);
        var same2 = BattleRoomFsm.apply(same1.nextState(), new BattleRoomFsm.RoomCommand.Disconnect(10002L, "s2"), t0 + 5000);
        var resB = BattleRoomFsm.apply(same2.nextState(),
                new BattleRoomFsm.RoomCommand.TimerTick(TimerType.DISCONNECT_TIMEOUT_P1, "m"), t0 + 20_000);
        assertEquals(FinishReason.DISCONNECT_TIMEOUT, resB.nextState().finishReason());
        assertEquals(10002L, resB.nextState().winnerId());
    }

    @Test
    void presenceExpireAnchorsGraceToExpectedExpiryAndRejectsStaleSession() {
        long t0 = 3_000_000L;
        RoomSnapshot playing = playingPvpRoom(t0);
        long expP1 = playing.p1().presenceExpiryMs();

        // Stale sessionGen must be rejected BEFORE touching room
        var staleSess = BattleRoomFsm.apply(playing,
                new BattleRoomFsm.RoomCommand.PresenceExpire(10001L, "old-s0", expP1), expP1 + 2_000);
        assertFalse(staleSess.stateChanged());
        assertEquals("STALE_PRESENCE_TIMER", staleSess.rejectReason());

        // Valid PresenceExpire fired 1_200ms late due to worker jitter anchors disconnectDeadline to expP1 + 15_000
        var validPe = BattleRoomFsm.apply(playing,
                new BattleRoomFsm.RoomCommand.PresenceExpire(10001L, "s1", expP1), expP1 + 1_200);
        assertTrue(validPe.stateChanged());
        assertFalse(validPe.nextState().p1().connected());
        assertEquals(expP1 + BattleRoomFsm.DISCONNECT_GRACE_MS, validPe.nextState().p1().disconnectDeadlineMs());
        assertTrue(validPe.validFromMs() >= expP1);
    }

    @Test
    void wrongSpamFourthAttemptWithinThreeSecondsTriggersCooldownAndCommitWindowIsBounded() {
        long t0 = 4_000_000L;
        RoomSnapshot playing = playingPvpRoom(t0);
        RoomSnapshot s = playing;

        // First 3 wrong attempts allowed without cooldown
        for (int i = 1; i <= 3; i++) {
            var out = BattleRoomFsm.apply(s,
                    new BattleRoomFsm.RoomCommand.SubmitAnswer(10001L, "s1", "w" + i, 1, "99"), t0 + 4_000 + i * 200L);
            assertTrue(out.stateChanged());
            assertTrue(out.answerResult().accepted());
            assertFalse(out.answerResult().correct());
            assertEquals(0L, out.answerResult().cooldownUntilMs());
            assertTrue(out.validUntilMs() <= playing.matchDeadlineMs());
            s = out.nextState();
        }

        // 4th wrong within 3s triggers 1.5s cooldown
        long fourthTime = t0 + 4_800;
        var out4 = BattleRoomFsm.apply(s,
                new BattleRoomFsm.RoomCommand.SubmitAnswer(10001L, "s1", "w4", 1, "99"), fourthTime);
        assertTrue(out4.stateChanged());
        assertEquals(fourthTime + BattleRoomFsm.WRONG_COOLDOWN_MS, out4.answerResult().cooldownUntilMs());
        assertEquals("COOLDOWN_TRIGGERED", out4.answerResult().reason());

        // Attempt during cooldown is rejected cleanly
        var blocked = BattleRoomFsm.apply(out4.nextState(),
                new BattleRoomFsm.RoomCommand.SubmitAnswer(10001L, "s1", "c1", 1, "2"), fourthTime + 500);
        assertFalse(blocked.stateChanged());
        assertEquals("COOLDOWN_ACTIVE", blocked.rejectReason());

        // Attempt at exact cooldown expiry succeeds
        var unblocked = BattleRoomFsm.apply(out4.nextState(),
                new BattleRoomFsm.RoomCommand.SubmitAnswer(10001L, "s1", "c2", 1, "2"),
                fourthTime + BattleRoomFsm.WRONG_COOLDOWN_MS);
        assertTrue(unblocked.stateChanged());
        assertTrue(unblocked.answerResult().correct());
        assertTrue(unblocked.validFromMs() >= fourthTime + BattleRoomFsm.WRONG_COOLDOWN_MS);
    }

    @Test
    void botPracticeAdvancesDeterministicallyAndWinsWithBotUserIdZero() {
        long t0 = 5_000_000L;
        RoomPlayerState p1 = new RoomPlayerState(
                10001L, "Human", "", 1500.0, "t1", "s1",
                false, 1, 0, 0, 0L, 0L, true, 0L, 0L, 0L, 0, 0L, List.of()
        );
        RoomPlayerState bot = new RoomPlayerState(
                0L, "AI 陪练对手", "", 1500.0, "", "BOT",
                true, 1, 0, 0, 0L, 0L, true, 0L, 0L, 0L, 0, 0L, List.of()
        );
        RoomSnapshot s0 = BattleRoomFsm.createInitial(
                9L, "bot-att", 2L, false, BattleType.BOT_PRACTICE, 1, 11,
                p1, bot, sampleQuestions(2), t0, 999L
        );
        // Human ready immediately enters COUNTDOWN because bot is pre-ready
        var o1 = BattleRoomFsm.apply(s0, new BattleRoomFsm.RoomCommand.MarkReady(10001L, "s1"), t0 + 100);
        assertEquals(RoomPhase.COUNTDOWN, o1.nextState().phase());

        var o2 = BattleRoomFsm.apply(o1.nextState(),
                new BattleRoomFsm.RoomCommand.TimerTick(TimerType.COUNTDOWN_END, "m"),
                o1.nextState().countdownEndMs());
        assertEquals(RoomPhase.PLAYING, o2.nextState().phase());
        long botT1 = o2.nextState().botNextActionMs();
        assertTrue(botT1 > o2.nextState().matchStartMs());
        assertEquals(o2.nextState().matchStartMs() + BattleRoomFsm.deterministicBotDelayMs(999L, 1), botT1);

        var botQ1 = BattleRoomFsm.apply(o2.nextState(),
                new BattleRoomFsm.RoomCommand.TimerTick(TimerType.BOT_ACTION, "m"), botT1);
        assertEquals(1, botQ1.nextState().p2().score());
        long botT2 = botQ1.nextState().botNextActionMs();

        var botWin = BattleRoomFsm.apply(botQ1.nextState(),
                new BattleRoomFsm.RoomCommand.TimerTick(TimerType.BOT_ACTION, "m"), botT2);
        assertEquals(RoomPhase.SETTLING, botWin.nextState().phase());
        assertEquals(FinishReason.COMPLETED, botWin.nextState().finishReason());
        assertEquals(0L, botWin.nextState().winnerId());
    }
}
