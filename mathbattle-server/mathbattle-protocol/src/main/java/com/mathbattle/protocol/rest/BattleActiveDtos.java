package com.mathbattle.protocol.rest;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.mathbattle.protocol.ws.WsMessages;

public final class BattleActiveDtos {
    private BattleActiveDtos() {
    }

    public enum ActiveBattleState {
        MATCHING,
        ACTIVE_ROOM,
        SETTLING,
        CONFIRMED,
        RECOVERING,
        NOT_FOUND
    }

    public record ActiveBattleResponse(
            ActiveBattleState state,
            @JsonSerialize(using = ToStringSerializer.class) Long battleId,
            @JsonSerialize(using = ToStringSerializer.class) Long runtimeGen,
            String ticketId,
            Integer playlistId,
            Long enqueuedAtMs,
            Integer retryAfterMs,
            WsMessages.RoomStateSnapshotPayload roomSnapshot,
            WsMessages.GameOverPayload outcome
    ) {
    }
}
