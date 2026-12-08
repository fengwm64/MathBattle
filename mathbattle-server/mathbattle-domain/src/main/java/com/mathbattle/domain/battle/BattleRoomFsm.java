package com.mathbattle.domain.battle;

import com.mathbattle.domain.question.AnswerJudge;
import com.mathbattle.domain.question.GeneratedQuestion;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SplittableRandom;

/**
 * Pure deterministic domain state machine for real-time math battles.
 * Owns all timing rules, cooldowns, bot progression, and winner determination.
 */
public final class BattleRoomFsm {

    public static final long READY_TIMEOUT_MS = 10_000L;
    public static final long COUNTDOWN_MS = 3_000L;
    public static final long PER_QUESTION_BUDGET_MS = 15_000L;
    public static final long DISCONNECT_GRACE_MS = 15_000L;
    public static final long PRESENCE_LEASE_MS = 25_000L;
    public static final long WRONG_SPAM_WINDOW_MS = 3_000L;
    public static final int WRONG_SPAM_THRESHOLD = 4;
    public static final long WRONG_COOLDOWN_MS = 1_500L;
    public static final long BOT_USER_ID = 0L;

    private BattleRoomFsm() {
    }

    public sealed interface RoomCommand permits
            RoomCommand.MarkReady,
            RoomCommand.SubmitAnswer,
            RoomCommand.Surrender,
            RoomCommand.Reconnect,
            RoomCommand.Disconnect,
            RoomCommand.PresenceExpire,
            RoomCommand.TimerTick {

        record MarkReady(long userId, String sessionGen) implements RoomCommand {
        }

        record SubmitAnswer(long userId, String sessionGen, String actionId,
                            int questionIndex, String rawAnswer) implements RoomCommand {
        }

        record Surrender(long userId, String sessionGen) implements RoomCommand {
        }

        record Reconnect(long userId, String newSessionGen) implements RoomCommand {
        }

        record Disconnect(long userId, String expectedSessionGen) implements RoomCommand {
        }

        record PresenceExpire(long userId, String expectedBoundSess, long expectedPresenceExpiryMs) implements RoomCommand {
        }

        record TimerTick(TimerType timerType, String timerMember) implements RoomCommand {
        }
    }

    public record ScheduledTimer(TimerType timerType, String member, long dueEpochMs) {
    }

    public record AnswerResult(
            boolean accepted,
            boolean correct,
            int questionIndex,
            String reason,
            long cooldownUntilMs,
            int newScore,
            int newCombo,
            String rawTrimmedAnswer,
            String canonicalAnswer
    ) {
    }

    public record FsmOutcome(
            RoomSnapshot nextState,
            boolean stateChanged,
            long validFromMs,
            long validUntilMs,
            AnswerResult answerResult,
            List<String> timersToRemove,
            List<ScheduledTimer> timersToAdd,
            boolean enteredSettling,
            String rejectReason
    ) {
    }

    public static RoomSnapshot createInitial(
            long battleId,
            String attemptId,
            long runtimeGeneration,
            boolean rated,
            BattleType battleType,
            Integer playlistId,
            Integer modeId,
            RoomPlayerState p1Initial,
            RoomPlayerState p2Initial,
            List<GeneratedQuestion> questions,
            long createdAtMs,
            long botSeed
    ) {
        Objects.requireNonNull(attemptId, "attemptId");
        Objects.requireNonNull(battleType, "battleType");
        Objects.requireNonNull(p1Initial, "p1Initial");
        Objects.requireNonNull(p2Initial, "p2Initial");
        Objects.requireNonNull(questions, "questions");

        long readyDeadline = createdAtMs + READY_TIMEOUT_MS;
        long episode = 1L;
        String readyMember = formatTimerMember(battleId, TimerType.READY_TIMEOUT, episode);
        RoomPlayerState p2 = (battleType == BattleType.BOT_PRACTICE) ? p2Initial.withReady(true) : p2Initial;

        return new RoomSnapshot(
                battleId,
                attemptId,
                runtimeGeneration,
                "1",
                rated,
                battleType,
                playlistId,
                modeId,
                RoomPhase.READY,
                false,
                null,
                null,
                p1Initial,
                p2,
                questions,
                readyDeadline,
                0L,
                0L,
                0L,
                0L,
                botSeed,
                0L,
                episode,
                Map.of(TimerType.READY_TIMEOUT.name(), readyMember)
        );
    }

    public static String formatTimerMember(long battleId, TimerType timerType, long episode) {
        return battleId + ":" + timerType.name() + ":" + episode;
    }

    public static FsmOutcome apply(RoomSnapshot snapshot, RoomCommand command, long nowMs) {
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(command, "command");

        if (snapshot.phase() == RoomPhase.SETTLING
                || snapshot.phase() == RoomPhase.CONFIRMED
                || snapshot.phase() == RoomPhase.ABORTED) {
            return rejected(snapshot, "ROOM_ALREADY_TERMINATED", null);
        }

        // PresenceExpire validates exact bound session & presence expiry BEFORE generic catch-up
        if (command instanceof RoomCommand.PresenceExpire pe) {
            if (snapshot.phase() != RoomPhase.PLAYING || !snapshot.isParticipant(pe.userId())) {
                return rejected(snapshot, "STALE_PRESENCE_TIMER", null);
            }
            RoomPlayerState target = snapshot.player(pe.userId());
            if (!target.connected()
                    || !Objects.equals(target.boundSessionGen(), pe.expectedBoundSess())
                    || target.presenceExpiryMs() != pe.expectedPresenceExpiryMs()
                    || nowMs < pe.expectedPresenceExpiryMs()) {
                return rejected(snapshot, "STALE_PRESENCE_TIMER", null);
            }
        }

        WorkState w = new WorkState(snapshot);
        catchUpDeadlines(w, nowMs);

        long minCooldownBoundary = 0L;
        if (command instanceof RoomCommand.SubmitAnswer sa && w.phase == RoomPhase.PLAYING && snapshot.isParticipant(sa.userId())) {
            RoomPlayerState p = w.player(sa.userId());
            if (p.cooldownUntilMs() > 0L && nowMs >= p.cooldownUntilMs()) {
                minCooldownBoundary = p.cooldownUntilMs();
            }
        }
        long expectedPeFloor = (command instanceof RoomCommand.PresenceExpire pe) ? pe.expectedPresenceExpiryMs() : 0L;
        long validFromMs = Math.max(w.maxFiredDeadlineMs, Math.max(minCooldownBoundary, expectedPeFloor));

        // Capture validUntilMs from remaining active deadlines AFTER catch-up and BEFORE player command,
        // unless catch-up itself entered SETTLING or command is solely a timer catch-up.
        long preCommandNextDeadline = w.minRemainingDeadline();
        AnswerResult answerResult = null;
        String rejectReason = null;

        if (!w.isTerminal()) {
            switch (command) {
                case RoomCommand.MarkReady mr -> rejectReason = applyMarkReady(w, mr, nowMs);
                case RoomCommand.SubmitAnswer sa -> {
                    AnswerApplyOutcome ao = applySubmitAnswer(w, sa, nowMs);
                    answerResult = ao.result;
                    rejectReason = ao.rejectReason;
                }
                case RoomCommand.Surrender sr -> rejectReason = applySurrender(w, sr, nowMs);
                case RoomCommand.Reconnect rc -> rejectReason = applyReconnect(w, rc, nowMs);
                case RoomCommand.Disconnect dc -> rejectReason = applyDisconnect(w, dc, nowMs);
                case RoomCommand.PresenceExpire pe -> {
                    // Already applied if due inside catchUpDeadlines!
                    if (!w.changed) {
                        rejectReason = "STALE_PRESENCE_TIMER";
                    }
                }
                case RoomCommand.TimerTick tt -> {
                    if (!w.changed) {
                        rejectReason = "TIMER_NOT_DUE";
                    }
                }
            }
        } else if (!(command instanceof RoomCommand.TimerTick || command instanceof RoomCommand.PresenceExpire)) {
            rejectReason = "ROOM_TIMED_OUT";
        }

        boolean stateChanged = w.changed;
        if (!stateChanged) {
            return rejected(snapshot, rejectReason != null ? rejectReason : "NO_STATE_CHANGE", answerResult);
        }

        long validUntilMs;
        if (command instanceof RoomCommand.TimerTick || command instanceof RoomCommand.PresenceExpire) {
            validUntilMs = w.minRemainingDeadline();
        } else {
            validUntilMs = preCommandNextDeadline;
        }
        if (validUntilMs <= validFromMs) {
            // Command and deadline occurred cleanly on boundary; ensure non-empty commit window only if remaining > now
            validUntilMs = w.isTerminal() ? Long.MAX_VALUE : w.minRemainingDeadline();
        }

        RoomSnapshot next = w.buildSnapshot();
        return new FsmOutcome(
                next,
                true,
                validFromMs,
                validUntilMs,
                answerResult,
                List.copyOf(w.timersToRemove),
                List.copyOf(w.timersToAdd.values()),
                next.phase() == RoomPhase.SETTLING && snapshot.phase() != RoomPhase.SETTLING,
                rejectReason
        );
    }

    private static FsmOutcome rejected(RoomSnapshot snapshot, String reason, AnswerResult answerResult) {
        return new FsmOutcome(snapshot, false, 0L, Long.MAX_VALUE, answerResult, List.of(), List.of(), false, reason);
    }

    private static void catchUpDeadlines(WorkState w, long nowMs) {
        while (!w.isTerminal()) {
            long minTs = w.minActiveDeadline();
            if (minTs == Long.MAX_VALUE || minTs > nowMs) {
                break;
            }
            w.maxFiredDeadlineMs = Math.max(w.maxFiredDeadlineMs, minTs);

            // Strict same-millisecond precedence:
            if (w.phase == RoomPhase.READY && w.readyDeadlineMs == minTs) {
                enterSettling(w, FinishReason.READY_TIMEOUT, null, minTs);
            } else if (w.phase == RoomPhase.COUNTDOWN && w.countdownEndMs == minTs) {
                enterPlaying(w, minTs);
            } else if (w.phase == RoomPhase.PLAYING && w.matchDeadlineMs == minTs) {
                resolveMatchTimeout(w, minTs);
            } else if (w.phase == RoomPhase.PLAYING && (w.isP1DisconnectAt(minTs) || w.isP2DisconnectAt(minTs))) {
                resolveDisconnectTimeout(w, minTs);
            } else if (w.phase == RoomPhase.PLAYING && w.isP1PresenceAt(minTs)) {
                expirePresenceSlot(w, true, minTs);
            } else if (w.phase == RoomPhase.PLAYING && w.isP2PresenceAt(minTs)) {
                expirePresenceSlot(w, false, minTs);
            } else if (w.phase == RoomPhase.PLAYING && w.battleType == BattleType.BOT_PRACTICE && w.botNextActionMs == minTs) {
                advanceBotAction(w, minTs);
            } else {
                break;
            }
        }
    }

    private static String applyMarkReady(WorkState w, RoomCommand.MarkReady mr, long nowMs) {
        if (!w.isParticipant(mr.userId())) {
            return "NOT_PARTICIPANT";
        }
        if (w.phase != RoomPhase.READY) {
            return w.phase == RoomPhase.COUNTDOWN || w.phase == RoomPhase.PLAYING ? null : "INVALID_PHASE_FOR_READY";
        }
        RoomPlayerState p = w.player(mr.userId());
        if (!p.ready()) {
            w.setPlayer(mr.userId(), p.withReady(true));
        }
        if (w.p1.ready() && w.p2.ready()) {
            w.phase = RoomPhase.COUNTDOWN;
            w.readyDeadlineMs = 0L;
            w.cancelTimer(TimerType.READY_TIMEOUT);
            w.countdownEndMs = nowMs + COUNTDOWN_MS;
            w.scheduleTimer(TimerType.COUNTDOWN_END, w.countdownEndMs);
        }
        return null;
    }

    private record AnswerApplyOutcome(AnswerResult result, String rejectReason) {
    }

    private static AnswerApplyOutcome applySubmitAnswer(WorkState w, RoomCommand.SubmitAnswer sa, long nowMs) {
        if (!w.isParticipant(sa.userId())) {
            return new AnswerApplyOutcome(null, "NOT_PARTICIPANT");
        }
        RoomPlayerState p = w.player(sa.userId());
        if (w.phase != RoomPhase.PLAYING) {
            return new AnswerApplyOutcome(
                    new AnswerResult(false, false, sa.questionIndex(), "PHASE_NOT_PLAYING",
                            p.cooldownUntilMs(), p.score(), p.combo(), "", ""),
                    "PHASE_NOT_PLAYING"
            );
        }
        if (nowMs < p.cooldownUntilMs()) {
            return new AnswerApplyOutcome(
                    new AnswerResult(false, false, sa.questionIndex(), "COOLDOWN_ACTIVE",
                            p.cooldownUntilMs(), p.score(), p.combo(), "", ""),
                    "COOLDOWN_ACTIVE"
            );
        }
        if (sa.questionIndex() != p.currentQuestionIndex()
                || sa.questionIndex() < 1
                || sa.questionIndex() > w.questions.size()) {
            return new AnswerApplyOutcome(
                    new AnswerResult(false, false, sa.questionIndex(), "STALE_QUESTION_INDEX",
                            p.cooldownUntilMs(), p.score(), p.combo(), "", ""),
                    "STALE_QUESTION_INDEX"
            );
        }

        GeneratedQuestion q = w.questions.get(sa.questionIndex() - 1);
        AnswerJudge.JudgmentResult judge = AnswerJudge.judge(q.answerSpec(), q.correctAnswer(), sa.rawAnswer());
        int responseMs = (int) Math.max(0L, nowMs - p.questionShownAtMs());

        PlayerAnswerRecord prev = null;
        for (PlayerAnswerRecord existing : p.answers()) {
            if (existing.questionIndex() == q.questionIndex()) {
                prev = existing;
                break;
            }
        }
        int prevAttempts = prev != null ? prev.attemptCount() : 0;
        int prevErrors = prev != null ? prev.errorCount() : 0;

        PlayerAnswerRecord nextRec = new PlayerAnswerRecord(
                q.questionIndex(),
                q.modeId(),
                q.pedagogicalFingerprint(),
                q.prompt(),
                q.correctAnswer(),
                clampAnswerForStorage(judge.rawTrimmedAnswer().isEmpty() ? "未作答" : judge.rawTrimmedAnswer()),
                judge.correct(),
                prevAttempts + 1,
                judge.correct() ? prevErrors : prevErrors + 1,
                responseMs,
                nowMs
        );
        List<PlayerAnswerRecord> updatedAnswers = p.upsertedAnswers(nextRec);

        if (judge.correct()) {
            int newScore = p.score() + 1;
            int newCombo = p.combo() + 1;
            long newTotalTime = p.totalTimeMs() + responseMs;
            int nextIdx = p.currentQuestionIndex() + 1;
            long nextShown = nextIdx <= w.questions.size() ? nowMs : p.questionShownAtMs();
            RoomPlayerState updatedPlayer = p.withProgress(
                    nextIdx, newScore, newCombo, newTotalTime, nextShown,
                    0L, 0, 0L, updatedAnswers
            );
            w.setPlayer(sa.userId(), updatedPlayer);
            if (nextIdx > w.questions.size()) {
                enterSettling(w, FinishReason.COMPLETED, sa.userId(), nowMs);
            }
            return new AnswerApplyOutcome(
                    new AnswerResult(true, true, q.questionIndex(), judge.reason(), 0L,
                            newScore, newCombo, judge.rawTrimmedAnswer(), judge.canonicalAnswer()),
                    null
            );
        } else {
            long winStart = p.recentWrongWindowStartMs();
            int wrongCount = p.recentWrongCount();
            if (winStart == 0L || (nowMs - winStart) > WRONG_SPAM_WINDOW_MS) {
                winStart = nowMs;
                wrongCount = 1;
            } else {
                wrongCount++;
            }
            long cooldownUntil = 0L;
            if (wrongCount >= WRONG_SPAM_THRESHOLD) {
                cooldownUntil = nowMs + WRONG_COOLDOWN_MS;
                wrongCount = 0;
                winStart = 0L;
            }
            RoomPlayerState updatedPlayer = p.withProgress(
                    p.currentQuestionIndex(), p.score(), 0, p.totalTimeMs(), p.questionShownAtMs(),
                    cooldownUntil, wrongCount, winStart, updatedAnswers
            );
            w.setPlayer(sa.userId(), updatedPlayer);
            String reason = cooldownUntil > 0L ? "COOLDOWN_TRIGGERED" : judge.reason();
            return new AnswerApplyOutcome(
                    new AnswerResult(true, false, q.questionIndex(), reason, cooldownUntil,
                            p.score(), 0, judge.rawTrimmedAnswer(), judge.canonicalAnswer()),
                    null
            );
        }
    }

    private static String applySurrender(WorkState w, RoomCommand.Surrender sr, long nowMs) {
        if (!w.isParticipant(sr.userId())) {
            return "NOT_PARTICIPANT";
        }
        if (w.phase != RoomPhase.PLAYING) {
            return "PHASE_NOT_PLAYING";
        }
        long winnerId = (sr.userId() == w.p1.userId()) ? w.p2.userId() : w.p1.userId();
        enterSettling(w, FinishReason.SURRENDER, winnerId, nowMs);
        return null;
    }

    private static String applyReconnect(WorkState w, RoomCommand.Reconnect rc, long nowMs) {
        if (!w.isParticipant(rc.userId())) {
            return "NOT_PARTICIPANT";
        }
        boolean isP1 = rc.userId() == w.p1.userId();
        RoomPlayerState p = isP1 ? w.p1 : w.p2;
        w.cancelTimer(isP1 ? TimerType.DISCONNECT_TIMEOUT_P1 : TimerType.DISCONNECT_TIMEOUT_P2);
        w.cancelTimer(isP1 ? TimerType.PRESENCE_EXPIRE_P1 : TimerType.PRESENCE_EXPIRE_P2);

        long nextPresenceExpiry = 0L;
        if (w.phase == RoomPhase.PLAYING) {
            nextPresenceExpiry = nowMs + PRESENCE_LEASE_MS;
            w.scheduleTimer(isP1 ? TimerType.PRESENCE_EXPIRE_P1 : TimerType.PRESENCE_EXPIRE_P2, nextPresenceExpiry);
        }
        w.setPlayer(rc.userId(), p.withConnection(rc.newSessionGen(), true, nextPresenceExpiry, 0L));
        return null;
    }

    private static String applyDisconnect(WorkState w, RoomCommand.Disconnect dc, long nowMs) {
        if (!w.isParticipant(dc.userId())) {
            return "NOT_PARTICIPANT";
        }
        boolean isP1 = dc.userId() == w.p1.userId();
        RoomPlayerState p = isP1 ? w.p1 : w.p2;
        if (!Objects.equals(p.boundSessionGen(), dc.expectedSessionGen()) || !p.connected()) {
            return "STALE_DISCONNECT";
        }
        w.cancelTimer(isP1 ? TimerType.PRESENCE_EXPIRE_P1 : TimerType.PRESENCE_EXPIRE_P2);
        long graceDeadline = 0L;
        if (w.phase == RoomPhase.PLAYING) {
            graceDeadline = nowMs + DISCONNECT_GRACE_MS;
            w.scheduleTimer(isP1 ? TimerType.DISCONNECT_TIMEOUT_P1 : TimerType.DISCONNECT_TIMEOUT_P2, graceDeadline);
        }
        w.setPlayer(dc.userId(), p.withConnection(p.boundSessionGen(), false, 0L, graceDeadline));
        return null;
    }

    private static void enterPlaying(WorkState w, long eventTimeMs) {
        w.phase = RoomPhase.PLAYING;
        w.countdownEndMs = 0L;
        w.cancelTimer(TimerType.COUNTDOWN_END);
        w.matchStartMs = eventTimeMs;
        w.matchDeadlineMs = eventTimeMs + (long) w.questions.size() * PER_QUESTION_BUDGET_MS;
        w.scheduleTimer(TimerType.MATCH_TIMEOUT, w.matchDeadlineMs);

        w.p1 = initPlayingPlayer(w, true, w.p1, eventTimeMs);
        w.p2 = initPlayingPlayer(w, false, w.p2, eventTimeMs);

        if (w.battleType == BattleType.BOT_PRACTICE && w.questions.size() > 0) {
            w.botNextActionMs = eventTimeMs + deterministicBotDelayMs(w.botSeed, 1);
            w.scheduleTimer(TimerType.BOT_ACTION, w.botNextActionMs);
        }
        w.changed = true;
    }

    private static RoomPlayerState initPlayingPlayer(WorkState w, boolean isP1, RoomPlayerState p, long eventTimeMs) {
        boolean isHuman = p.userId() != BOT_USER_ID;
        long presenceExp = 0L;
        long discDeadline = 0L;
        if (isHuman) {
            if (p.connected()) {
                presenceExp = eventTimeMs + PRESENCE_LEASE_MS;
                w.scheduleTimer(isP1 ? TimerType.PRESENCE_EXPIRE_P1 : TimerType.PRESENCE_EXPIRE_P2, presenceExp);
            } else {
                discDeadline = eventTimeMs + DISCONNECT_GRACE_MS;
                w.scheduleTimer(isP1 ? TimerType.DISCONNECT_TIMEOUT_P1 : TimerType.DISCONNECT_TIMEOUT_P2, discDeadline);
            }
        }
        return new RoomPlayerState(
                p.userId(), p.username(), p.avatarUrl(), p.rating(), p.ticketId(), p.boundSessionGen(),
                p.ready(), 1, 0, 0, 0L, eventTimeMs,
                p.connected(), presenceExp, discDeadline, 0L, 0, 0L, List.of()
        );
    }

    private static void expirePresenceSlot(WorkState w, boolean isP1, long presenceDeadlineMs) {
        RoomPlayerState p = isP1 ? w.p1 : w.p2;
        w.cancelTimer(isP1 ? TimerType.PRESENCE_EXPIRE_P1 : TimerType.PRESENCE_EXPIRE_P2);
        long graceDeadline = presenceDeadlineMs + DISCONNECT_GRACE_MS;
        w.scheduleTimer(isP1 ? TimerType.DISCONNECT_TIMEOUT_P1 : TimerType.DISCONNECT_TIMEOUT_P2, graceDeadline);
        RoomPlayerState nextP = p.withConnection(p.boundSessionGen(), false, 0L, graceDeadline);
        if (isP1) w.p1 = nextP;
        else w.p2 = nextP;
        w.changed = true;
    }

    private static void resolveMatchTimeout(WorkState w, long eventTimeMs) {
        Long winnerId = determineScoreWinner(w.p1, w.p2);
        enterSettling(w, FinishReason.TIME_UP, winnerId, eventTimeMs);
    }

    private static void resolveDisconnectTimeout(WorkState w, long eventTimeMs) {
        boolean p1TimedOut = w.isP1DisconnectAt(eventTimeMs);
        boolean p2TimedOut = w.isP2DisconnectAt(eventTimeMs);
        Long winnerId;
        if (p1TimedOut && p2TimedOut) {
            winnerId = determineScoreWinner(w.p1, w.p2);
        } else if (p1TimedOut) {
            winnerId = w.p2.userId();
        } else {
            winnerId = w.p1.userId();
        }
        enterSettling(w, FinishReason.DISCONNECT_TIMEOUT, winnerId, eventTimeMs);
    }

    private static void advanceBotAction(WorkState w, long eventTimeMs) {
        w.cancelTimer(TimerType.BOT_ACTION);
        int qIdx = w.p2.currentQuestionIndex();
        if (qIdx < 1 || qIdx > w.questions.size()) {
            w.botNextActionMs = 0L;
            return;
        }
        GeneratedQuestion q = w.questions.get(qIdx - 1);
        int responseMs = (int) Math.max(100L, eventTimeMs - w.p2.questionShownAtMs());
        PlayerAnswerRecord rec = new PlayerAnswerRecord(
                q.questionIndex(), q.modeId(), q.pedagogicalFingerprint(), q.prompt(),
                q.correctAnswer(), q.correctAnswer(), true, 1, 0, responseMs, eventTimeMs
        );
        int newScore = w.p2.score() + 1;
        int newCombo = w.p2.combo() + 1;
        long newTotalTime = w.p2.totalTimeMs() + responseMs;
        int nextIdx = qIdx + 1;
        long nextShown = nextIdx <= w.questions.size() ? eventTimeMs : w.p2.questionShownAtMs();
        w.p2 = w.p2.withProgress(nextIdx, newScore, newCombo, newTotalTime, nextShown,
                0L, 0, 0L, w.p2.upsertedAnswers(rec));

        if (nextIdx > w.questions.size()) {
            enterSettling(w, FinishReason.COMPLETED, BOT_USER_ID, eventTimeMs);
        } else {
            w.botNextActionMs = eventTimeMs + deterministicBotDelayMs(w.botSeed, nextIdx);
            w.scheduleTimer(TimerType.BOT_ACTION, w.botNextActionMs);
            w.changed = true;
        }
    }

    private static Long determineScoreWinner(RoomPlayerState p1, RoomPlayerState p2) {
        if (p1.score() > p2.score()) return p1.userId();
        if (p2.score() > p1.score()) return p2.userId();
        return null; // Explicit DRAW
    }

    private static void enterSettling(WorkState w, FinishReason reason, Long winnerId, long eventTimeMs) {
        w.phase = RoomPhase.SETTLING;
        w.finishReason = reason;
        w.winnerId = winnerId;
        w.finishedAtMs = eventTimeMs;
        w.readyDeadlineMs = 0L;
        w.countdownEndMs = 0L;
        w.botNextActionMs = 0L;
        w.clearAllTimers();
        w.changed = true;
    }

    public static long deterministicBotDelayMs(long botSeed, int questionIndex) {
        SplittableRandom rnd = new SplittableRandom(botSeed ^ (questionIndex * 0x9E3779B97F4A7C15L));
        double u1 = Math.max(1e-6, rnd.nextDouble());
        double u2 = rnd.nextDouble();
        double z = Math.sqrt(-2.0 * Math.log(u1)) * Math.cos(2.0 * Math.PI * u2);
        // Log-normal around ~3400ms, clamped to human-like [2200, 5800] ms
        long raw = Math.round(Math.exp(Math.log(3400.0) + 0.28 * z));
        return Math.max(2_200L, Math.min(5_800L, raw));
    }

    private static final class WorkState {
        final long battleId;
        final String attemptId;
        final long runtimeGeneration;
        final String roomVersion;
        final boolean rated;
        final BattleType battleType;
        final Integer playlistId;
        final Integer modeId;
        final List<GeneratedQuestion> questions;
        final long botSeed;
        final boolean admitted;

        RoomPhase phase;
        FinishReason finishReason;
        Long winnerId;
        RoomPlayerState p1;
        RoomPlayerState p2;
        long readyDeadlineMs;
        long countdownEndMs;
        long matchStartMs;
        long matchDeadlineMs;
        long botNextActionMs;
        long finishedAtMs;
        long timerEpisode;

        final Map<String, String> activeTimers;
        final Set<String> timersToRemove = new LinkedHashSet<>();
        final Map<String, ScheduledTimer> timersToAdd = new LinkedHashMap<>();
        long maxFiredDeadlineMs = 0L;
        boolean changed = false;

        WorkState(RoomSnapshot s) {
            this.battleId = s.battleId();
            this.attemptId = s.attemptId();
            this.runtimeGeneration = s.runtimeGeneration();
            this.roomVersion = s.roomVersion();
            this.rated = s.rated();
            this.battleType = s.battleType();
            this.playlistId = s.playlistId();
            this.modeId = s.modeId();
            this.questions = s.questions();
            this.botSeed = s.botSeed();
            this.admitted = s.admitted();

            this.phase = s.phase();
            this.finishReason = s.finishReason();
            this.winnerId = s.winnerId();
            this.p1 = s.p1();
            this.p2 = s.p2();
            this.readyDeadlineMs = s.readyDeadlineMs();
            this.countdownEndMs = s.countdownEndMs();
            this.matchStartMs = s.matchStartMs();
            this.matchDeadlineMs = s.matchDeadlineMs();
            this.botNextActionMs = s.botNextActionMs();
            this.finishedAtMs = s.finishedAtMs();
            this.timerEpisode = s.timerEpisode();
            this.activeTimers = new HashMap<>(s.activeTimerMembers());
        }

        boolean isTerminal() {
            return phase == RoomPhase.SETTLING || phase == RoomPhase.CONFIRMED || phase == RoomPhase.ABORTED;
        }

        boolean isParticipant(long userId) {
            return p1.userId() == userId || (p2.userId() == userId && userId != BOT_USER_ID);
        }

        RoomPlayerState player(long userId) {
            if (p1.userId() == userId) return p1;
            if (p2.userId() == userId) return p2;
            throw new IllegalArgumentException("Not participant: " + userId);
        }

        void setPlayer(long userId, RoomPlayerState updated) {
            if (p1.userId() == userId) {
                p1 = updated;
            } else {
                p2 = updated;
            }
            changed = true;
        }

        boolean isP1DisconnectAt(long ts) {
            return !p1.connected() && p1.disconnectDeadlineMs() == ts && ts > 0L;
        }

        boolean isP2DisconnectAt(long ts) {
            return !p2.connected() && p2.disconnectDeadlineMs() == ts && ts > 0L;
        }

        boolean isP1PresenceAt(long ts) {
            return p1.connected() && p1.userId() != BOT_USER_ID && p1.presenceExpiryMs() == ts && ts > 0L;
        }

        boolean isP2PresenceAt(long ts) {
            return p2.connected() && p2.userId() != BOT_USER_ID && p2.presenceExpiryMs() == ts && ts > 0L;
        }

        long minActiveDeadline() {
            long min = Long.MAX_VALUE;
            if (phase == RoomPhase.READY) {
                if (readyDeadlineMs > 0L) min = Math.min(min, readyDeadlineMs);
            } else if (phase == RoomPhase.COUNTDOWN) {
                if (countdownEndMs > 0L) min = Math.min(min, countdownEndMs);
            } else if (phase == RoomPhase.PLAYING) {
                if (matchDeadlineMs > 0L) min = Math.min(min, matchDeadlineMs);
                if (!p1.connected() && p1.disconnectDeadlineMs() > 0L) min = Math.min(min, p1.disconnectDeadlineMs());
                if (!p2.connected() && p2.disconnectDeadlineMs() > 0L) min = Math.min(min, p2.disconnectDeadlineMs());
                if (p1.connected() && p1.userId() != BOT_USER_ID && p1.presenceExpiryMs() > 0L) min = Math.min(min, p1.presenceExpiryMs());
                if (p2.connected() && p2.userId() != BOT_USER_ID && p2.presenceExpiryMs() > 0L) min = Math.min(min, p2.presenceExpiryMs());
                if (battleType == BattleType.BOT_PRACTICE && botNextActionMs > 0L) min = Math.min(min, botNextActionMs);
            }
            return min;
        }

        long minRemainingDeadline() {
            return isTerminal() ? Long.MAX_VALUE : minActiveDeadline();
        }

        void scheduleTimer(TimerType type, long dueEpochMs) {
            cancelTimer(type);
            timerEpisode++;
            String member = formatTimerMember(battleId, type, timerEpisode);
            activeTimers.put(type.name(), member);
            timersToAdd.put(type.name(), new ScheduledTimer(type, member, dueEpochMs));
        }

        void cancelTimer(TimerType type) {
            String prev = activeTimers.remove(type.name());
            if (prev != null) {
                ScheduledTimer pendingAdd = timersToAdd.remove(type.name());
                if (pendingAdd == null || !pendingAdd.member().equals(prev)) {
                    timersToRemove.add(prev);
                }
            }
        }

        void clearAllTimers() {
            List<String> keys = new ArrayList<>(activeTimers.keySet());
            keys.sort(Comparator.naturalOrder());
            for (String key : keys) {
                String member = activeTimers.remove(key);
                ScheduledTimer pendingAdd = timersToAdd.remove(key);
                if (member != null && (pendingAdd == null || !pendingAdd.member().equals(member))) {
                    timersToRemove.add(member);
                }
            }
        }

        RoomSnapshot buildSnapshot() {
            return new RoomSnapshot(
                    battleId, attemptId, runtimeGeneration, roomVersion, rated, battleType, playlistId, modeId,
                    phase, admitted, finishReason, winnerId, p1, p2, questions,
                    readyDeadlineMs, countdownEndMs, matchStartMs, matchDeadlineMs, botNextActionMs,
                    botSeed, finishedAtMs, timerEpisode, Map.copyOf(activeTimers)
            );
        }
    }

    private static String clampAnswerForStorage(String raw) {
        if (raw == null) {
            return "";
        }
        if (raw.length() <= 64) {
            return raw;
        }
        int end = 64;
        if (Character.isHighSurrogate(raw.charAt(end - 1))) {
            end--;
        }
        return raw.substring(0, end);
    }
}
