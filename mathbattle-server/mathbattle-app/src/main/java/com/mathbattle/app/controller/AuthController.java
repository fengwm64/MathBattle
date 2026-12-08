package com.mathbattle.app.controller;

import com.mathbattle.domain.application.AuthUseCase;
import com.mathbattle.protocol.common.ApiResponse;
import com.mathbattle.protocol.rest.AuthAndUserDtos;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "认证接口")
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    private final AuthUseCase authUseCase;

    public AuthController(AuthUseCase authUseCase) {
        this.authUseCase = authUseCase;
    }

    @Operation(summary = "微信小程序登录（code 换双 Token，绝不下发 session_key）")
    @PostMapping("/wx-login")
    public ApiResponse<AuthAndUserDtos.AuthTokenResponse> wxLogin(@Valid @RequestBody AuthAndUserDtos.WxLoginRequest req) {
        return ApiResponse.ok(DtoMapper.toAuthTokenDto(authUseCase.wxLogin(req.code())));
    }

    @Operation(summary = "开发/压测环境 Mock 登录")
    @PostMapping("/mock-login")
    public ApiResponse<AuthAndUserDtos.AuthTokenResponse> mockLogin(@Valid @RequestBody AuthAndUserDtos.MockLoginRequest req) {
        return ApiResponse.ok(DtoMapper.toAuthTokenDto(authUseCase.mockLogin(req.mockUserKey(), req.username())));
    }

    @Operation(summary = "刷新双 Token")
    @PostMapping("/refresh")
    public ApiResponse<AuthAndUserDtos.AuthTokenResponse> refresh(@Valid @RequestBody AuthAndUserDtos.RefreshTokenRequest req) {
        var pair = authUseCase.refresh(req.refreshToken());
        return ApiResponse.ok(new AuthAndUserDtos.AuthTokenResponse(
                pair.accessToken(), pair.refreshToken(), pair.expiresInSec(), false, null));
    }

    @Operation(summary = "登出并吊销 Refresh Token")
    @PostMapping("/logout")
    public ApiResponse<Void> logout(@Valid @RequestBody AuthAndUserDtos.RefreshTokenRequest req) {
        authUseCase.logout(req.refreshToken());
        return ApiResponse.ok("已退出登录", null);
    }
}
