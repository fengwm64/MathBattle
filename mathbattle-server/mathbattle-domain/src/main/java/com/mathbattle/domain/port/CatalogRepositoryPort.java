package com.mathbattle.domain.port;

import com.mathbattle.domain.question.ModeSpec;
import com.mathbattle.domain.question.PlaylistSpec;
import com.mathbattle.domain.question.RankTierSpec;

import java.util.List;
import java.util.Optional;

public interface CatalogRepositoryPort {
    List<RankTierSpec> getTiersWithModes();

    Optional<ModeSpec> findModeById(int modeId);

    List<ModeSpec> getAllModes();

    List<PlaylistSpec> getPlaylists();

    Optional<PlaylistSpec> findPlaylistById(int playlistId);
}
