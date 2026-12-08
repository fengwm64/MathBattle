package com.mathbattle.app.controller;

import com.mathbattle.app.web.SecurityAuthInterceptor;
import com.mathbattle.infra.battle.BattleActiveQueryService;
import com.mathbattle.protocol.common.ApiResponse;
import com.mathbattle.protocol.rest.BattleActiveDtos;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "实时对战状态核对")
@RestController
@RequestMapping("/api/v1/battle")
public class BattleController {
    private final BattleActiveQueryService activeQueryService;

    public BattleController(BattleActiveQueryService activeQueryService) {
        this.activeQueryService = activeQueryService;
    }

    @Operation(summary = "查询精确 ticketId 生命周期状态或最近活跃对局与10分钟内终局（零空洞交接契约）")
    @GetMapping("/active")
    public ApiResponse<BattleActiveDtos.ActiveBattleResponse> active(
            @RequestAttribute(SecurityAuthInterceptor.ATTR_USER_ID) long userId,
            @RequestParam(required = false) String ticketId) {
        return ApiResponse.ok(activeQueryService.queryActiveState(userId, ticketId));
    }
}
