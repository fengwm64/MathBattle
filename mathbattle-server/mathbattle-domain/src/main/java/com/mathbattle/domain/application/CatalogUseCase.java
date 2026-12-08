package com.mathbattle.domain.application;

import com.mathbattle.domain.port.CatalogRepositoryPort;
import com.mathbattle.domain.question.PlaylistSpec;
import com.mathbattle.domain.question.RankTierSpec;

import java.util.List;

public final class CatalogUseCase {
    private final CatalogRepositoryPort catalogRepo;

    public CatalogUseCase(CatalogRepositoryPort catalogRepo) {
        this.catalogRepo = catalogRepo;
    }

    public record CatalogOverview(List<RankTierSpec> tiers, List<PlaylistSpec> rankedPlaylists) {
    }

    public CatalogOverview getOverview() {
        return new CatalogOverview(catalogRepo.getTiersWithModes(), catalogRepo.getPlaylists());
    }
}
