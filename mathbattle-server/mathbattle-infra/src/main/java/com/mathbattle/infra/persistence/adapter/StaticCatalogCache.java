package com.mathbattle.infra.persistence.adapter;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mathbattle.domain.port.CatalogRepositoryPort;
import com.mathbattle.domain.question.AnswerFormat;
import com.mathbattle.domain.question.ModeSpec;
import com.mathbattle.domain.question.PlaylistSpec;
import com.mathbattle.domain.question.QuestionRecipeRegistry;
import com.mathbattle.domain.question.QuestionSetAssembler;
import com.mathbattle.domain.question.RankTierSpec;
import com.mathbattle.domain.user.ClientCapability;
import com.mathbattle.infra.persistence.entity.GameModeEntity;
import com.mathbattle.infra.persistence.entity.RankTierEntity;
import com.mathbattle.infra.persistence.entity.RankTierModeEntity;
import com.mathbattle.infra.persistence.entity.RankedPlaylistEntity;
import com.mathbattle.infra.persistence.entity.RankedPlaylistModeEntity;
import com.mathbattle.infra.persistence.mapper.GameModeMapper;
import com.mathbattle.infra.persistence.mapper.RankTierMapper;
import com.mathbattle.infra.persistence.mapper.RankTierModeMapper;
import com.mathbattle.infra.persistence.mapper.RankedPlaylistMapper;
import com.mathbattle.infra.persistence.mapper.RankedPlaylistModeMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Repository;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Loads static catalog metadata (8 tiers, 33 modes, 5 ranked playlists) at startup,
 * validates recipe bindings and Handwriting compatibility across all enabled modes,
 * and freezes into immutable in-memory collections (no Redis/Caffeine overhead needed).
 */
@Repository
@Order(1)
public class StaticCatalogCache implements CatalogRepositoryPort, ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(StaticCatalogCache.class);

    private final RankTierMapper tierMapper;
    private final GameModeMapper modeMapper;
    private final RankTierModeMapper tierModeMapper;
    private final RankedPlaylistMapper playlistMapper;
    private final RankedPlaylistModeMapper playlistModeMapper;
    private final ObjectMapper objectMapper;
    private final QuestionRecipeRegistry recipeRegistry = new QuestionRecipeRegistry();

    private volatile List<RankTierSpec> tiers = List.of();
    private volatile Map<Integer, ModeSpec> modeMap = Map.of();
    private volatile List<ModeSpec> allModes = List.of();
    private volatile List<PlaylistSpec> playlists = List.of();
    private volatile Map<Integer, PlaylistSpec> playlistMap = Map.of();

    public StaticCatalogCache(
            RankTierMapper tierMapper,
            GameModeMapper modeMapper,
            RankTierModeMapper tierModeMapper,
            RankedPlaylistMapper playlistMapper,
            RankedPlaylistModeMapper playlistModeMapper,
            ObjectMapper objectMapper
    ) {
        this.tierMapper = tierMapper;
        this.modeMapper = modeMapper;
        this.tierModeMapper = tierModeMapper;
        this.playlistMapper = playlistMapper;
        this.playlistModeMapper = playlistModeMapper;
        this.objectMapper = objectMapper;
    }

    @Override
    public void run(ApplicationArguments args) {
        reloadAndValidate();
    }

    public synchronized void reloadAndValidate() {
        List<GameModeEntity> modeEntities = modeMapper.selectList(null);
        List<ModeSpec> parsedModes = modeEntities.stream()
                .map(this::toModeSpec)
                .sorted(Comparator.comparingInt(ModeSpec::modeId))
                .toList();

        QuestionSetAssembler validatorAssembler = new QuestionSetAssembler(recipeRegistry);
        for (ModeSpec mode : parsedModes) {
            if (!recipeRegistry.supports(mode.recipeCode())) {
                throw new IllegalStateException("Mode " + mode.modeId() + " references unknown recipe " + mode.recipeCode());
            }
            if (mode.enabled()) {
                validatorAssembler.assemble(mode, 1, 12345L, mode.requiredCapabilities());
            }
        }

        Map<Integer, ModeSpec> byModeId = parsedModes.stream()
                .collect(Collectors.toUnmodifiableMap(ModeSpec::modeId, Function.identity()));

        Map<Integer, List<Integer>> modesByTier = tierModeMapper.selectList(null).stream()
                .collect(Collectors.groupingBy(RankTierModeEntity::getTierId,
                        Collectors.mapping(RankTierModeEntity::getModeId, Collectors.toList())));

        List<RankTierSpec> parsedTiers = tierMapper.selectList(null).stream()
                .sorted(Comparator.comparingInt(RankTierEntity::getSortOrder))
                .map(t -> {
                    List<ModeSpec> tierModes = modesByTier.getOrDefault(t.getId(), List.of()).stream()
                            .map(byModeId::get)
                            .filter(m -> m != null && m.enabled())
                            .sorted(Comparator.comparingInt(ModeSpec::modeId))
                            .toList();
                    return new RankTierSpec(
                            t.getId(),
                            t.getTierCode(),
                            t.getTierName(),
                            t.getMinRating().doubleValue(),
                            t.getSortOrder(),
                            tierModes
                    );
                })
                .toList();

        Map<Integer, List<Integer>> modesByPlaylist = playlistModeMapper.selectList(null).stream()
                .collect(Collectors.groupingBy(RankedPlaylistModeEntity::getPlaylistId,
                        Collectors.mapping(RankedPlaylistModeEntity::getModeId, Collectors.toList())));

        List<PlaylistSpec> parsedPlaylists = playlistMapper.selectList(null).stream()
                .sorted(Comparator.comparingInt(RankedPlaylistEntity::getSortOrder))
                .map(p -> new PlaylistSpec(
                        p.getId(),
                        p.getPlaylistCode(),
                        p.getPlaylistName(),
                        p.getDescription(),
                        parseCapabilities(p.getRequiredCapabilitiesJson()),
                        p.getQuestionCount(),
                        p.getSortOrder(),
                        Boolean.TRUE.equals(p.getEnabled()),
                        modesByPlaylist.getOrDefault(p.getId(), List.of()).stream().sorted().toList()
                ))
                .toList();

        this.allModes = parsedModes;
        this.modeMap = byModeId;
        this.tiers = parsedTiers;
        this.playlists = parsedPlaylists;
        this.playlistMap = parsedPlaylists.stream()
                .collect(Collectors.toUnmodifiableMap(PlaylistSpec::playlistId, Function.identity()));

        log.info("StaticCatalogCache validated and loaded {} tiers, {} modes, {} ranked playlists",
                parsedTiers.size(), parsedModes.size(), parsedPlaylists.size());
    }

    @Override
    public List<RankTierSpec> getTiersWithModes() {
        return tiers;
    }

    @Override
    public Optional<ModeSpec> findModeById(int modeId) {
        return Optional.ofNullable(modeMap.get(modeId));
    }

    @Override
    public List<ModeSpec> getAllModes() {
        return allModes;
    }

    @Override
    public List<PlaylistSpec> getPlaylists() {
        return playlists;
    }

    @Override
    public Optional<PlaylistSpec> findPlaylistById(int playlistId) {
        return Optional.ofNullable(playlistMap.get(playlistId));
    }

    private ModeSpec toModeSpec(GameModeEntity e) {
        try {
            List<String> fmtStrs = objectMapper.readValue(e.getAllowedFormatsJson(), new TypeReference<>() {});
            Set<AnswerFormat> formats = fmtStrs.stream().map(AnswerFormat::valueOf).collect(Collectors.toUnmodifiableSet());
            Set<ClientCapability> caps = parseCapabilities(e.getRequiredCapabilitiesJson());
            Map<String, Object> params = objectMapper.readValue(e.getRecipeParamsJson(), new TypeReference<>() {});
            return new ModeSpec(
                    e.getId(),
                    e.getModeName(),
                    e.getDescription(),
                    e.getDifficulty(),
                    formats,
                    caps,
                    e.getRecipeCode(),
                    params,
                    e.getMinHumanMs(),
                    e.getQuestionCount(),
                    Boolean.TRUE.equals(e.getEnabled())
            );
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to parse mode JSON for modeId=" + e.getId(), ex);
        }
    }

    private Set<ClientCapability> parseCapabilities(String json) {
        try {
            List<String> list = objectMapper.readValue(json, new TypeReference<>() {});
            return list.stream().map(ClientCapability::valueOf).collect(Collectors.toUnmodifiableSet());
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to parse capabilities JSON: " + json, ex);
        }
    }
}
