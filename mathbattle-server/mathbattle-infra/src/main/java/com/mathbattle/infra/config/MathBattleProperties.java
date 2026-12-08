package com.mathbattle.infra.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "mathbattle")
public record MathBattleProperties(
        JwtProperties jwt,
        WeChatProperties wechat,
        AuthProperties auth,
        RustFsProperties rustfs,
        ModelProperties model,
        String nodeId,
        WsProperties ws,
        WorkersProperties workers,
        KafkaProperties kafka
) {
    public record JwtProperties(String secret, long accessTtlSec, long refreshTtlSec) {
    }

    public record WeChatProperties(String appid, String appsecret) {
    }

    public record AuthProperties(boolean devMockEnabled) {
    }

    public record RustFsProperties(String endpoint, String publicEndpoint, String region,
                                   String accessKey, String secretKey, String bucket, boolean pathStyle) {
    }

    public record ModelProperties(String objectKey, String filename, String version, String sha256,
                                  String labelMapVersion, long sizeBytes) {
    }

    public record WsProperties(int port, boolean enabled, int maxFramesPerSec) {
    }

    public record WorkersProperties(boolean enabled, int maxActiveRooms) {
    }

    public record KafkaProperties(String battleConfirmedTopic) {
    }
}
