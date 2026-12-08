package com.mathbattle.infra.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mathbattle.domain.common.DomainException;
import com.mathbattle.domain.common.ErrorCode;
import com.mathbattle.domain.port.WeChatAuthPort;
import com.mathbattle.infra.config.MathBattleProperties;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class WeChatAuthAdapter implements WeChatAuthPort {
    private final RestClient restClient;
    private final MathBattleProperties props;
    private final ObjectMapper objectMapper;

    public WeChatAuthAdapter(RestClient weChatRestClient, MathBattleProperties props, ObjectMapper objectMapper) {
        this.restClient = weChatRestClient;
        this.props = props;
        this.objectMapper = objectMapper;
    }

    @Override
    public WeChatSession exchangeCode(String code) {
        String appid = props.wechat().appid();
        String secret = props.wechat().appsecret();
        if (appid == null || appid.isBlank() || secret == null || secret.isBlank()) {
            throw new DomainException(ErrorCode.BAD_REQUEST, "未配置微信小程序 AppID/AppSecret，请使用 mock-login 或补全环境变量");
        }

        String url = "https://api.weixin.qq.com/sns/jscode2session"
                + "?appid=" + appid
                + "&secret=" + secret
                + "&js_code=" + code
                + "&grant_type=authorization_code";

        String body = restClient.get().uri(url).retrieve().body(String.class);
        try {
            JsonNode node = objectMapper.readTree(body);
            if (node.has("errcode") && node.get("errcode").asInt(0) != 0) {
                throw new DomainException(ErrorCode.BAD_REQUEST, "微信认证失败: " + node.path("errmsg").asText("unknown"));
            }
            String openid = node.path("openid").asText("");
            String sessionKey = node.path("session_key").asText("");
            if (openid.isBlank()) {
                throw new DomainException(ErrorCode.BAD_REQUEST, "微信未返回有效 openid");
            }
            return new WeChatSession(openid, sessionKey);
        } catch (DomainException e) {
            throw e;
        } catch (Exception e) {
            throw new DomainException(ErrorCode.INTERNAL_ERROR, "解析微信登录响应失败", e);
        }
    }
}
