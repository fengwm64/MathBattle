package com.mathbattle.app.controller;

import com.mathbattle.domain.application.ModelAssetUseCase;
import com.mathbattle.protocol.common.ApiResponse;
import com.mathbattle.protocol.rest.GameAndErrorbookDtos;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "端侧推理模型资源")
@RestController
@RequestMapping("/api/v1/model")
public class ModelController {
    private final ModelAssetUseCase modelUseCase;

    public ModelController(ModelAssetUseCase modelUseCase) {
        this.modelUseCase = modelUseCase;
    }

    @Operation(summary = "获取最新端侧 MobileNetV3 ONNX 模型链接、SHA-256 与标签映射版本")
    @GetMapping("/latest")
    public ApiResponse<GameAndErrorbookDtos.ModelLatestResponse> latest() {
        var m = modelUseCase.getLatestModel();
        return ApiResponse.ok(new GameAndErrorbookDtos.ModelLatestResponse(
                m.url(), m.filename(), m.version(), m.sha256(), m.labelMapVersion(), m.sizeBytes()));
    }
}
