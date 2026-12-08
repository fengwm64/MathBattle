package com.mathbattle.domain.port;

public interface MessageDeliveryPort {

    void sendToUser(long userId, String envelopeJson);

    void kickConnection(String nodeId, String connId, String envelopeJson);
}
