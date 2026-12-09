package com.mathbattle.protocol.rest;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.util.List;
import java.util.Set;

public final class GameAndErrorbookDtos {
    private GameAndErrorbookDtos() {
    }

    public record GameModeDto(
            int modeId,
            String modeName,
            String description,
            int difficulty,
            Set<String> allowedFormats,
            Set<String> requiredCapabilities,
            int minHumanMs,
            int defaultQuestionCount
    ) {
    }

    public record TierCategoryDto(
            int tierId,
            String tierCode,
            String tierName,
            double minRating,
            List<GameModeDto> modes
    ) {
    }

    public record RankedPlaylistDto(
            int playlistId,
            String playlistCode,
            String playlistName,
            String description,
            Set<String> requiredCapabilities,
            int questionCount,
            List<Integer> modeIds
    ) {
    }

    public record CatalogOverviewDto(
            List<TierCategoryDto> tiers,
            List<RankedPlaylistDto> rankedPlaylists
    ) {
    }

    public record AnswerSpecDto(
            String format,
            String inputHint,
            int maxLength,
            int fixedWidth,
            boolean requireReduced,
            String allowedChars,
            Set<String> requiredCapabilities
    ) {
    }

    /**
     * Client-facing question DTO: NEVER carries correctAnswer!
     */
    public record PracticeQuestionDto(
            int questionIndex,
            int modeId,
            String modeName,
            String prompt,
            AnswerSpecDto answerSpec,
            String pedagogicalFingerprint,
            String skillTag
    ) {
    }

    public record PracticeStartResponse(
            String sessionId,
            int modeId,
            String modeName,
            List<PracticeQuestionDto> questions
    ) {
    }

    public record PracticeSingleAnswerRequest(
            @NotBlank String sessionId,
            int questionIndex,
            @NotNull String answer
    ) {
    }

    public record PracticeSingleAnswerResponse(
            int questionIndex,
            boolean correct,
            String reason
    ) {
    }

    public record PracticeAnswerItem(
            int questionIndex,
            String answer,
            Integer responseTimeMs
    ) {
    }

    public record PracticeCheckRequest(
            @NotBlank String sessionId,
            @NotNull @Valid List<PracticeAnswerItem> answers
    ) {
    }

    public record QuestionCheckDetailDto(
            int questionIndex,
            boolean correct,
            String submittedAnswer,
            String correctAnswer,
            String reason
    ) {
    }

    public record PracticeCheckResponse(
            String sessionId,
            int totalQuestions,
            int correctCount,
            double accuracyPercent,
            List<QuestionCheckDetailDto> details
    ) {
    }

    public record LeaderboardEntryDto(
            long rank,
            @JsonSerialize(using = ToStringSerializer.class) Long userId,
            String username,
            String avatarUrl,
            double rating,
            long winGames,
            int totalGames
    ) {
    }

    public record LeaderboardResponse(
            boolean ready,
            long myRank,
            long myTotalPlayers,
            double myPercentile,
            int myStarLevel,
            List<LeaderboardEntryDto> entries
    ) {
    }

    public record ErrorbookItemDto(
            @JsonSerialize(using = ToStringSerializer.class) Long id,
            int modeId,
            String modeName,
            String pedagogicalFingerprint,
            String questionContent,
            String correctAnswer,
            String lastWrongAnswer,
            int errorCount,
            boolean mastered,
            int masteryLevel,
            Instant nextReviewAt,
            Instant lastOccurredAt
    ) {
    }

    public record ModeCountDto(int modeId, String modeName, long count) {
    }

    public record ErrorbookStatsDto(
            long totalErrors,
            List<ModeCountDto> byMode,
            List<ErrorbookItemDto> topFrequent
    ) {
    }

    public record ErrorbookPracticeResponse(
            String sessionId,
            Integer modeId,
            String studyTip,
            List<String> focusSkillTags,
            List<PracticeQuestionDto> questions
    ) {
    }

    public record ModelLatestResponse(
            String url,
            String filename,
            String version,
            String sha256,
            String labelMapVersion,
            long sizeBytes
    ) {
    }
}
