package com.mathbattle.domain.port;

public interface WeChatAuthPort {
    record WeChatSession(String openid, String sessionKey) {
    }

    WeChatSession exchangeCode(String code);
}
