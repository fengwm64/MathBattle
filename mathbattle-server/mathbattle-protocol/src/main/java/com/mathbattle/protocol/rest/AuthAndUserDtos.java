package com.mathbattle.protocol.rest;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;

public final class AuthAndUserDtos {
    private AuthAndUserDtos() {
    }

    public record WxLoginRequest(@NotBlank String code) {
    }

    public record MockLoginRequest(@NotBlank String mockUserKey, String username) {
    }

    public record RefreshTokenRequest(@NotBlank String refreshToken) {
    }

    public record UserProfileDto(
            @JsonSerialize(using = ToStringSerializer.class) Long userId,
            String username,
            String avatarUrl,
            int currentTierId,
            double rating,
            double ratingRd,
            @JsonSerialize(using = ToStringSerializer.class) Long ratingRevision,
            int totalGames,
            int winGames,
            double winRatePercent,
            long exp,
            long coins,
            int creditScore,
            String status
    ) {
    }

    public record AuthTokenResponse(
            String accessToken,
            String refreshToken,
            long expiresInSec,
            boolean newUser,
            UserProfileDto user
    ) {
    }

    public record UserStatsDto(
            @JsonSerialize(using = ToStringSerializer.class) Long userId,
            String username,
            String avatarUrl,
            int currentTierId,
            double rating,
            int totalGames,
            int winGames,
            double winRatePercent,
            long rank,
            long totalPlayers,
            double percentile,
            int starLevel
    ) {
    }

    public record UpdateProfileRequest(
            @Size(min = 2, max = 20, message = "用户名长度应在2-20个字符之间") String username,
            String avatarKey,
            @Min(1) @Max(8) Integer currentTierId
    ) {
    }

    public record AvatarPresignRequest(
            @NotBlank String contentType,
            @Min(1) @Max(2_097_152) long contentLengthBytes
    ) {
    }

    public record AvatarPresignResponse(
            String uploadUrl,
            String objectKey,
            String publicUrl,
            long expiresInSec
    ) {
    }

    public record BattleHistoryItemDto(
            @JsonSerialize(using = ToStringSerializer.class) Long battleId,
            String battleType,
            String modeName,
            @JsonSerialize(using = ToStringSerializer.class) Long opponentId,
            String opponentUsername,
            String opponentAvatarUrl,
            int userScore,
            int opponentScore,
            String result,
            double ratingDelta,
            Instant finishedAt
    ) {
    }
}
