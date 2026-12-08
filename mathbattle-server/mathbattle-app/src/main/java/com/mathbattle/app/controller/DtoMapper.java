package com.mathbattle.app.controller;

import com.mathbattle.domain.application.AuthUseCase;
import com.mathbattle.domain.application.ErrorbookUseCase;
import com.mathbattle.domain.errorbook.ErrorbookItem;
import com.mathbattle.domain.port.BattleHistoryPort;
import com.mathbattle.domain.question.AnswerSpec;
import com.mathbattle.domain.question.GeneratedQuestion;
import com.mathbattle.domain.question.ModeSpec;
import com.mathbattle.domain.question.PlaylistSpec;
import com.mathbattle.domain.question.RankTierSpec;
import com.mathbattle.domain.user.UserProfile;
import com.mathbattle.protocol.rest.AuthAndUserDtos;
import com.mathbattle.protocol.rest.GameAndErrorbookDtos;

import java.util.Set;
import java.util.stream.Collectors;

final class DtoMapper {
    private DtoMapper() {
    }

    static AuthAndUserDtos.UserProfileDto toProfileDto(UserProfile p, String avatarUrl) {
        return new AuthAndUserDtos.UserProfileDto(
                p.id(),
                p.username(),
                avatarUrl,
                p.currentTierId(),
                p.ratingState().rating(),
                p.ratingState().ratingRd(),
                p.ratingState().ratingRevision(),
                p.ratingState().totalGames(),
                p.ratingState().winGames(),
                p.ratingState().winRatePercent(),
                p.exp(),
                p.coins(),
                p.creditScore(),
                p.status().name()
        );
    }

    static AuthAndUserDtos.AuthTokenResponse toAuthTokenDto(AuthUseCase.LoginResult res) {
        return new AuthAndUserDtos.AuthTokenResponse(
                res.tokens().accessToken(),
                res.tokens().refreshToken(),
                res.tokens().expiresInSec(),
                res.newUser(),
                toProfileDto(res.profile(), res.resolvedAvatarUrl())
        );
    }

    static AuthAndUserDtos.BattleHistoryItemDto toHistoryDto(BattleHistoryPort.HistoryItem h) {
        return new AuthAndUserDtos.BattleHistoryItemDto(
                h.battleId(),
                h.battleType(),
                h.modeName(),
                h.opponentId(),
                h.opponentUsername(),
                h.opponentAvatarUrl(),
                h.userScore(),
                h.opponentScore(),
                h.result(),
                h.ratingDelta(),
                h.finishedAt()
        );
    }

    static GameAndErrorbookDtos.GameModeDto toModeDto(ModeSpec m) {
        return new GameAndErrorbookDtos.GameModeDto(
                m.modeId(),
                m.modeName(),
                m.description(),
                m.difficulty(),
                m.allowedFormats().stream().map(Enum::name).collect(Collectors.toUnmodifiableSet()),
                m.requiredCapabilities().stream().map(Enum::name).collect(Collectors.toUnmodifiableSet()),
                m.minHumanMs(),
                m.defaultQuestionCount()
        );
    }

    static GameAndErrorbookDtos.TierCategoryDto toTierDto(RankTierSpec t) {
        return new GameAndErrorbookDtos.TierCategoryDto(
                t.tierId(),
                t.tierCode(),
                t.tierName(),
                t.minRating(),
                t.modes().stream().map(DtoMapper::toModeDto).toList()
        );
    }

    static GameAndErrorbookDtos.RankedPlaylistDto toPlaylistDto(PlaylistSpec p) {
        return new GameAndErrorbookDtos.RankedPlaylistDto(
                p.playlistId(),
                p.playlistCode(),
                p.playlistName(),
                p.description(),
                p.requiredCapabilities().stream().map(Enum::name).collect(Collectors.toUnmodifiableSet()),
                p.questionCount(),
                p.modeIds()
        );
    }

    static GameAndErrorbookDtos.AnswerSpecDto toAnswerSpecDto(AnswerSpec s) {
        Set<String> caps = s.requiredCapabilities().stream().map(Enum::name).collect(Collectors.toUnmodifiableSet());
        return new GameAndErrorbookDtos.AnswerSpecDto(
                s.format().name(),
                s.inputHint().name(),
                s.maxLength(),
                s.fixedWidth(),
                s.requireReduced(),
                s.allowedChars(),
                caps
        );
    }

    static GameAndErrorbookDtos.PracticeQuestionDto toPracticeQuestionDto(GeneratedQuestion q, String modeName) {
        return new GameAndErrorbookDtos.PracticeQuestionDto(
                q.questionIndex(),
                q.modeId(),
                modeName,
                q.prompt(),
                toAnswerSpecDto(q.answerSpec()),
                q.pedagogicalFingerprint(),
                q.skillTag()
        );
    }

    static GameAndErrorbookDtos.PracticeQuestionDto toPracticeQuestionDto(ErrorbookUseCase.ErrorbookPracticeQuestion q) {
        return new GameAndErrorbookDtos.PracticeQuestionDto(
                q.questionIndex(),
                q.modeId(),
                q.modeName(),
                q.prompt(),
                toAnswerSpecDto(q.answerSpec()),
                q.pedagogicalFingerprint(),
                "ERRORBOOK_REVIEW"
        );
    }

    static GameAndErrorbookDtos.ErrorbookItemDto toErrorbookItemDto(ErrorbookItem e) {
        return new GameAndErrorbookDtos.ErrorbookItemDto(
                e.id(),
                e.modeId(),
                e.modeName(),
                e.pedagogicalFingerprint(),
                e.questionContent(),
                e.correctAnswer(),
                e.lastWrongAnswer(),
                e.errorCount(),
                e.mastered(),
                e.masteryLevel(),
                e.nextReviewAt(),
                e.lastOccurredAt()
        );
    }
}
