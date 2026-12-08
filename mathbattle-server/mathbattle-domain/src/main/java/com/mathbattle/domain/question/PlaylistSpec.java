package com.mathbattle.domain.question;

import com.mathbattle.domain.user.ClientCapability;

import java.util.List;
import java.util.Set;

public record PlaylistSpec(
        int playlistId,
        String playlistCode,
        String playlistName,
        String description,
        Set<ClientCapability> requiredCapabilities,
        int questionCount,
        int sortOrder,
        boolean enabled,
        List<Integer> modeIds
) {
}
