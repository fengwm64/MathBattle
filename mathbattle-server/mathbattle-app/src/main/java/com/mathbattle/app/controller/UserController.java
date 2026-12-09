package com.mathbattle.app.controller;

import com.mathbattle.app.web.SecurityAuthInterceptor;
import com.mathbattle.domain.application.UserProfileUseCase;
import com.mathbattle.domain.port.ObjectStoragePort;
import com.mathbattle.domain.user.DefaultIdentityPolicy;
import com.mathbattle.protocol.common.ApiResponse;
import com.mathbattle.protocol.common.PageResult;
import com.mathbattle.protocol.rest.AuthAndUserDtos;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "用户中心")
@RestController
@RequestMapping("/api/v1/user")
public class UserController {
    private final UserProfileUseCase profileUseCase;
    private final ObjectStoragePort objectStorage;

    public UserController(UserProfileUseCase profileUseCase, ObjectStoragePort objectStorage) {
        this.profileUseCase = profileUseCase;
        this.objectStorage = objectStorage;
    }

    @Operation(summary = "获取个人资料")
    @GetMapping("/profile")
    public ApiResponse<AuthAndUserDtos.UserProfileDto> getProfile(
            @RequestAttribute(SecurityAuthInterceptor.ATTR_USER_ID) long userId) {
        var view = profileUseCase.getProfile(userId);
        return ApiResponse.ok(DtoMapper.toProfileDto(view.profile(), view.avatarUrl()));
    }

    @Operation(summary = "更新用户名、头像 Key 或默认年级段位")
    @PutMapping("/profile")
    public ApiResponse<AuthAndUserDtos.UserProfileDto> updateProfile(
            @RequestAttribute(SecurityAuthInterceptor.ATTR_USER_ID) long userId,
            @Valid @RequestBody AuthAndUserDtos.UpdateProfileRequest req) {
        var view = profileUseCase.updateProfile(userId, req.username(), req.avatarKey(), req.currentTierId());
        return ApiResponse.ok(DtoMapper.toProfileDto(view.profile(), view.avatarUrl()));
    }

    @Operation(summary = "获取个人战绩统计与实时榜单星级（0~100 百分位）")
    @GetMapping("/stats")
    public ApiResponse<AuthAndUserDtos.UserStatsDto> getStats(
            @RequestAttribute(SecurityAuthInterceptor.ATTR_USER_ID) long userId) {
        var stats = profileUseCase.getStats(userId);
        var p = stats.profile();
        var r = stats.rankSummary();
        String avatarUrl = DefaultIdentityPolicy.resolveAvatarUrlOrSeed(
                p.avatarKey(), p.id(), objectStorage);
        return ApiResponse.ok(new AuthAndUserDtos.UserStatsDto(
                p.id(),
                p.username(),
                avatarUrl,
                p.currentTierId(),
                p.ratingState().rating(),
                p.ratingState().totalGames(),
                p.ratingState().winGames(),
                p.ratingState().winRatePercent(),
                r.rank(),
                r.totalPlayers(),
                r.percentile(),
                r.starLevel()
        ));
    }

    @Operation(summary = "申请 RustFS 头像 PUT 预签名直传 URL")
    @PostMapping("/avatar/presign")
    public ApiResponse<AuthAndUserDtos.AvatarPresignResponse> presignAvatar(
            @RequestAttribute(SecurityAuthInterceptor.ATTR_USER_ID) long userId,
            @Valid @RequestBody AuthAndUserDtos.AvatarPresignRequest req) {
        var p = profileUseCase.presignAvatarUpload(userId, req.contentType(), req.contentLengthBytes());
        return ApiResponse.ok(new AuthAndUserDtos.AvatarPresignResponse(
                p.uploadUrl(), p.objectKey(), p.publicUrl(), p.expiresInSec()));
    }

    @Operation(summary = "分页查询个人对战历史")
    @GetMapping("/history")
    public ApiResponse<PageResult<AuthAndUserDtos.BattleHistoryItemDto>> getHistory(
            @RequestAttribute(SecurityAuthInterceptor.ATTR_USER_ID) long userId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize) {
        var res = profileUseCase.getHistory(userId, page, pageSize);
        var items = res.items().stream().map(DtoMapper::toHistoryDto).toList();
        return ApiResponse.ok(new PageResult<>(items, res.total(), res.page(), res.pageSize(), res.totalPages()));
    }
}
