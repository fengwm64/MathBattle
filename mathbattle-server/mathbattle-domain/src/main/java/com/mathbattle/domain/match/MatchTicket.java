package com.mathbattle.domain.match;

import com.mathbattle.domain.user.ClientCapability;

import java.util.Objects;
import java.util.Set;

public record MatchTicket(
        long userId,
        String ticketId,
        int playlistId,
        double rating,
        double rd,
        long enqueuedAtMs,
        String sessionGen,
        String capabilityRev,
        Set<ClientCapability> capabilities
) {
    public MatchTicket {
        Objects.requireNonNull(ticketId, "ticketId");
        Objects.requireNonNull(sessionGen, "sessionGen");
        Objects.requireNonNull(capabilityRev, "capabilityRev");
        capabilities = capabilities == null ? Set.of() : Set.copyOf(capabilities);
    }
}
