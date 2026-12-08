package com.mathbattle.app.controller;

import com.mathbattle.app.web.SecurityAuthInterceptor;
import com.mathbattle.domain.application.ErrorbookUseCase;
import com.mathbattle.protocol.common.ApiResponse;
import com.mathbattle.protocol.common.PageResult;
import com.mathbattle.protocol.rest.GameAndErrorbookDtos;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "错题本")
@RestController
@RequestMapping("/api/v1/errorbook")
public class ErrorbookController {
    private final ErrorbookUseCase errorbookUseCase;

    public ErrorbookController(ErrorbookUseCase errorbookUseCase) {
        this.errorbookUseCase = errorbookUseCase;
    }

    @Operation(summary = "分页获取聚合后的个人错题列表")
    @GetMapping("/list")
    public ApiResponse<PageResult<GameAndErrorbookDtos.ErrorbookItemDto>> list(
            @RequestAttribute(SecurityAuthInterceptor.ATTR_USER_ID) long userId,
            @RequestParam(required = false) Integer modeId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize) {
        var pageData = errorbookUseCase.list(userId, modeId, page, pageSize);
        var items = pageData.items().stream().map(DtoMapper::toErrorbookItemDto).toList();
        return ApiResponse.ok(new PageResult<>(
                items, pageData.total(), pageData.page(), pageData.pageSize(), pageData.totalPages()));
    }

    @Operation(summary = "获取错题本统计信息与高频错题 Top5")
    @GetMapping("/stats")
    public ApiResponse<GameAndErrorbookDtos.ErrorbookStatsDto> stats(
            @RequestAttribute(SecurityAuthInterceptor.ATTR_USER_ID) long userId) {
        var st = errorbookUseCase.stats(userId);
        var byMode = st.byMode().stream()
                .map(m -> new GameAndErrorbookDtos.ModeCountDto(m.modeId(), m.modeName(), m.count()))
                .toList();
        var top = st.topFrequent().stream().map(DtoMapper::toErrorbookItemDto).toList();
        return ApiResponse.ok(new GameAndErrorbookDtos.ErrorbookStatsDto(st.totalErrors(), byMode, top));
    }

    @Operation(summary = "生成错题针对性巩固练习（支持间隔重复与规则型提分建议）")
    @GetMapping("/practice")
    public ApiResponse<GameAndErrorbookDtos.ErrorbookPracticeResponse> practice(
            @RequestAttribute(SecurityAuthInterceptor.ATTR_USER_ID) long userId,
            @RequestParam(required = false) Integer modeId,
            @RequestParam(defaultValue = "5") int count) {
        var started = errorbookUseCase.startErrorPractice(userId, modeId, count);
        var questions = started.questions().stream()
                .map(DtoMapper::toPracticeQuestionDto)
                .toList();
        return ApiResponse.ok(new GameAndErrorbookDtos.ErrorbookPracticeResponse(
                started.sessionId(),
                started.modeId(),
                started.prescription().studyTip(),
                started.prescription().focusSkillTags(),
                questions
        ));
    }

    @Operation(summary = "标记指定指纹错题为已掌握")
    @DeleteMapping("/{fingerprint}")
    public ApiResponse<Void> markMastered(
            @RequestAttribute(SecurityAuthInterceptor.ATTR_USER_ID) long userId,
            @PathVariable String fingerprint) {
        boolean updated = errorbookUseCase.markMastered(userId, fingerprint);
        return updated ? ApiResponse.ok("已标记掌握", null) : ApiResponse.error(404, "未找到该错题记录");
    }
}
