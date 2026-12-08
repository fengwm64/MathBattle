package com.mathbattle.app.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mathbattle.domain.common.ErrorCode;
import com.mathbattle.domain.port.TokenServicePort;
import com.mathbattle.protocol.common.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.nio.charset.StandardCharsets;

@Component
public class SecurityAuthInterceptor implements HandlerInterceptor {
    public static final String ATTR_USER_ID = "CURRENT_USER_ID";

    private final TokenServicePort tokenService;
    private final ObjectMapper objectMapper;

    public SecurityAuthInterceptor(TokenServicePort tokenService, ObjectMapper objectMapper) {
        this.tokenService = tokenService;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String token = extractToken(request);
        var claimsOpt = tokenService.verifyAccessToken(token);
        if (claimsOpt.isEmpty()) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write(objectMapper.writeValueAsString(
                    ApiResponse.error(ErrorCode.UNAUTHORIZED.code(), ErrorCode.UNAUTHORIZED.defaultMessage())));
            return false;
        }
        request.setAttribute(ATTR_USER_ID, claimsOpt.get().userId());
        return true;
    }

    private String extractToken(HttpServletRequest request) {
        String auth = request.getHeader("Authorization");
        if (auth != null && auth.startsWith("Bearer ")) {
            return auth.substring(7).trim();
        }
        String legacy = request.getHeader("token");
        return legacy != null ? legacy.trim() : null;
    }
}
