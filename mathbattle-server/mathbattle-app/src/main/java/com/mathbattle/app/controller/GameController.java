package com.mathbattle.app.controller;

import com.mathbattle.app.web.SecurityAuthInterceptor;
import com.mathbattle.domain.application.CatalogUseCase;
import com.mathbattle.domain.application.LeaderboardUseCase;
import com.mathbattle.domain.application.PracticeUseCase;
import com.mathbattle.domain.user.ClientCapability;
import com.mathbattle.protocol.common.ApiResponse;
import com.mathbattle.protocol.rest.GameAndErrorbookDtos;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

@Tag(name = "题库、练习与排行榜")
@RestController
@RequestMapping("/api/v1/game")
public class GameController {
    private final CatalogUseCase catalogUseCase;
    private final PracticeUseCase practiceUseCase;
    private final LeaderboardUseCase leaderboardUseCase;

    public GameController(
            CatalogUseCase catalogUseCase,
            PracticeUseCase practiceUseCase,
            LeaderboardUseCase leaderboardUseCase
    ) {
        this.catalogUseCase = catalogUseCase;
        this.practiceUseCase = practiceUseCase;
        this.leaderboardUseCase = leaderboardUseCase;
    }

    @Operation(summary = "获取 8 个年级分类、33 种练习模式与 5 个高流动性排位赛场")
    @GetMapping("/categories")
    public ApiResponse<GameAndErrorbookDtos.CatalogOverviewDto> getCategories() {
        var overview = catalogUseCase.getOverview();
        return ApiResponse.ok(new GameAndErrorbookDtos.CatalogOverviewDto(
                overview.tiers().stream().map(DtoMapper::toTierDto).toList(),
                overview.rankedPlaylists().stream().map(DtoMapper::toPlaylistDto).toList()
        ));
    }

    @Operation(summary = "开始个人练习（零信任：响应绝不包含 correctAnswer）")
    @GetMapping("/practice/start")
    public ApiResponse<GameAndErrorbookDtos.PracticeStartResponse> startPractice(
            @RequestAttribute(SecurityAuthInterceptor.ATTR_USER_ID) long userId,
            @RequestParam int modeId,
            @RequestParam(defaultValue = "5") int count,
            @RequestParam(required = false) List<String> capabilities) {

        Set<ClientCapability> caps = parseCapabilities(capabilities);
        var started = practiceUseCase.startPractice(userId, modeId, count, caps);
        var questions = started.questions().stream()
                .map(q -> DtoMapper.toPracticeQuestionDto(q, started.mode().modeName()))
                .toList();
        return ApiResponse.ok(new GameAndErrorbookDtos.PracticeStartResponse(
                started.sessionId(),
                started.mode().modeId(),
                started.mode().modeName(),
                questions
        ));
    }

    @Operation(summary = "单题实时判题（零信任：响应绝不包含 correctAnswer，允许错误重试）")
    @PostMapping("/practice/answer")
    public ApiResponse<GameAndErrorbookDtos.PracticeSingleAnswerResponse> judgePracticeAnswer(
            @RequestAttribute(SecurityAuthInterceptor.ATTR_USER_ID) long userId,
            @Valid @RequestBody GameAndErrorbookDtos.PracticeSingleAnswerRequest req) {
        var result = practiceUseCase.judgePracticeAnswer(userId, req.sessionId(), req.questionIndex(), req.answer());
        return ApiResponse.ok(new GameAndErrorbookDtos.PracticeSingleAnswerResponse(
                result.questionIndex(),
                result.correct(),
                result.reason()
        ));
    }

    @Operation(summary = "提交个人练习/错题练习答卷并由服务端权威批改与入错题本")
    @PostMapping("/practice/check")
    public ApiResponse<GameAndErrorbookDtos.PracticeCheckResponse> checkPractice(
            @RequestAttribute(SecurityAuthInterceptor.ATTR_USER_ID) long userId,
            @Valid @RequestBody GameAndErrorbookDtos.PracticeCheckRequest req) {
        var submissions = req.answers().stream()
                .map(a -> new PracticeUseCase.AnswerSubmission(a.questionIndex(), a.answer(), a.responseTimeMs()))
                .toList();
        var result = practiceUseCase.checkPractice(userId, req.sessionId(), submissions);
        var detailDtos = result.details().stream()
                .map(d -> new GameAndErrorbookDtos.QuestionCheckDetailDto(
                        d.questionIndex(), d.correct(), d.submittedAnswer(), d.correctAnswer(), d.reason()))
                .toList();
        return ApiResponse.ok(new GameAndErrorbookDtos.PracticeCheckResponse(
                result.sessionId(),
                result.totalQuestions(),
                result.correctCount(),
                result.accuracyPercent(),
                detailDtos
        ));
    }

    @Operation(summary = "获取全服 Glicko-2 实时排行榜")
    @GetMapping("/leaderboard")
    public ApiResponse<GameAndErrorbookDtos.LeaderboardResponse> getLeaderboard(
            @RequestAttribute(SecurityAuthInterceptor.ATTR_USER_ID) long userId,
            @RequestParam(defaultValue = "50") int limit) {
        var view = leaderboardUseCase.getGlobalLeaderboard(userId, limit);
        var entries = view.entries().stream()
                .map(e -> new GameAndErrorbookDtos.LeaderboardEntryDto(
                        e.rank(), e.userId(), e.username(), e.avatarUrl(), e.rating(), e.winGames(), e.totalGames()))
                .toList();
        return ApiResponse.ok(new GameAndErrorbookDtos.LeaderboardResponse(
                view.ready(),
                view.myRank().rank(),
                view.myRank().totalPlayers(),
                view.myRank().percentile(),
                view.myRank().starLevel(),
                entries
        ));
    }

    private Set<ClientCapability> parseCapabilities(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return Set.of(ClientCapability.HANDWRITING_17);
        }
        Set<ClientCapability> set = EnumSet.noneOf(ClientCapability.class);
        for (String item : raw) {
            for (String part : item.split(",")) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) {
                    set.add(ClientCapability.valueOf(trimmed));
                }
            }
        }
        return set.isEmpty() ? Set.of(ClientCapability.HANDWRITING_17) : set;
    }
}
