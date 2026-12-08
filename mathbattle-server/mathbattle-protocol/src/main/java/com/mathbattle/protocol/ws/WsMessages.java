package com.mathbattle.protocol.ws;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.mathbattle.protocol.rest.GameAndErrorbookDtos;

import java.util.List;

public final class WsMessages {
    private WsMessages() {
    }

    public enum WsMessageType {
        AUTH,
        HEARTBEAT,
        MATCH_JOIN,
        MATCH_CANCEL,
        ROOM_READY,
        SUBMIT_ANSWER,
        SURRENDER,
        SYNC_REQ,

        AUTH_OK,
        KICKED,
        PONG,
        MATCH_FOUND,
        ROOM_STATE_SNAPSHOT,
        ANSWER_ACK,
        ROOM_SETTLING,
        GAME_OVER,
        ERROR
    }

    public record WsEnvelope<T>(
            WsMessageType type,
            @JsonSerialize(using = ToStringSerializer.class) Long battleId,
            @JsonSerialize(using = ToStringSerializer.class) Long runtimeGen,
            String roomVersion,
            String actionId,
            long timestamp,
            T data
    ) {
    }

    // ---- Client Payloads ----

    public record AuthPayload(String token, List<String> capabilities) {
    }

    public record MatchJoinPayload(int playlistId, String ticketId) {
    }

    public record MatchCancelPayload(String ticketId) {
    }

    public record SubmitAnswerPayload(int questionIndex, String answer) {
    }

    public record SyncReqPayload(String ticketId) {
    }

    // ---- Server Payloads ----

    public record AuthOkPayload(
            @JsonSerialize(using = ToStringSerializer.class) Long userId,
            String sessionGen,
            String capabilityRev,
            @JsonSerialize(using = ToStringSerializer.class) Long runtimeGen
    ) {
    }

    public record KickedPayload(String reason) {
    }

    public record PongPayload(
            long serverTimeMs,
            Long presenceExpiryMs
    ) {
    }

    public record MatchFoundPayload(
            @JsonSerialize(using = ToStringSerializer.class) Long battleId,
            @JsonSerialize(using = ToStringSerializer.class) Long runtimeGen,
            String battleType,
            boolean rated,
            String opponentUsername,
            String opponentAvatarUrl,
            double opponentRating,
            boolean advisory
    ) {
    }

    public record PlayerProgressDto(
            @JsonSerialize(using = ToStringSerializer.class) Long userId,
            String username,
            String avatarUrl,
            double rating,
            boolean ready,
            boolean connected,
            int currentQuestionIndex,
            int score,
            int combo,
            long cooldownUntilMs
    ) {
    }

    /**
     * Viewer-scoped room state snapshot. NEVER carries correctAnswer;
     * currentQuestion is non-null ONLY during PLAYING when currentQuestionIndex <= totalQuestions.
     */
    public record RoomStateSnapshotPayload(
            @JsonSerialize(using = ToStringSerializer.class) Long battleId,
            @JsonSerialize(using = ToStringSerializer.class) Long runtimeGen,
            String roomVersion,
            String phase,
            boolean rated,
            String battleType,
            int totalQuestions,
            long serverTimeMs,
            long phaseDeadlineMs,
            PlayerProgressDto self,
            PlayerProgressDto opponent,
            GameAndErrorbookDtos.PracticeQuestionDto currentQuestion
    ) {
    }

    public record AnswerAckPayload(
            String actionId,
            int questionIndex,
            boolean accepted,
            boolean correct,
            String reason,
            long cooldownUntilMs,
            int newScore,
            int newCombo
    ) {
    }

    public record RoomSettlingPayload(
            @JsonSerialize(using = ToStringSerializer.class) Long battleId,
            @JsonSerialize(using = ToStringSerializer.class) Long runtimeGen,
            String finishReason
    ) {
    }

    public record GameOverPayload(
            @JsonSerialize(using = ToStringSerializer.class) Long battleId,
            @JsonSerialize(using = ToStringSerializer.class) Long runtimeGen,
            String status,
            String finishReason,
            boolean rated,
            Long confirmedAtMs,
            @JsonSerialize(using = ToStringSerializer.class) Long winnerId,
            int p1Score,
            int p2Score,
            double p1RatingDelta,
            double p2RatingDelta,
            @JsonSerialize(using = ToStringSerializer.class) Long p1UserId,
            @JsonSerialize(using = ToStringSerializer.class) Long p2UserId
    ) {
    }

    public record ErrorPayload(
            int code,
            String message,
            String actionId
    ) {
    }
}
