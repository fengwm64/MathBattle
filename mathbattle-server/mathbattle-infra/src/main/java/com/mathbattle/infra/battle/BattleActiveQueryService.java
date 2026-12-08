package com.mathbattle.infra.battle;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mathbattle.domain.battle.RoomPhase;
import com.mathbattle.domain.port.RuntimeMetaPort;
import com.mathbattle.domain.port.RuntimeMetaPort.RecoveryState;
import com.mathbattle.domain.port.RuntimeMetaPort.RuntimeIncarnation;
import com.mathbattle.infra.persistence.entity.BattleRecordEntity;
import com.mathbattle.protocol.rest.BattleActiveDtos.ActiveBattleResponse;
import com.mathbattle.protocol.rest.BattleActiveDtos.ActiveBattleState;
import com.mathbattle.protocol.ws.WsMessages;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Objects;

@Service
public class BattleActiveQueryService {
    private static final int RECOVERING_RETRY_AFTER_MS = 1000;
    private static final int SETTLING_RETRY_AFTER_MS = 300;

    private final RuntimeMetaPort runtimeMeta;
    private final BattleActivePrimaryReadHelper primaryRead;
    private final RedisBattleRoomAdapter roomAdapter;
    private final RedisSessionRegistryAdapter sessionRegistry;
    private final BattleSnapshotMapper snapshotMapper;
    private final ObjectMapper objectMapper;

    public BattleActiveQueryService(
            RuntimeMetaPort runtimeMeta,
            BattleActivePrimaryReadHelper primaryRead,
            RedisBattleRoomAdapter roomAdapter,
            RedisSessionRegistryAdapter sessionRegistry,
            BattleSnapshotMapper snapshotMapper,
            ObjectMapper objectMapper
    ) {
        this.runtimeMeta = runtimeMeta;
        this.primaryRead = primaryRead;
        this.roomAdapter = roomAdapter;
        this.sessionRegistry = sessionRegistry;
        this.snapshotMapper = snapshotMapper;
        this.objectMapper = objectMapper;
    }

    public ActiveBattleResponse queryActiveState(long userId, String ticketId) {
        return queryActiveState(userId, ticketId, null);
    }

    /**
     * Package/test-visible overload allowing deterministic interleaving hooks right after Step 1.
     */
    public ActiveBattleResponse queryActiveState(long userId, String ticketId, Runnable afterStep1Hook) {
        if (ticketId != null && !ticketId.isBlank()) {
            return queryWithExactTicket(userId, ticketId.trim(), afterStep1Hook);
        }
        return queryRecentWithoutTicket(userId);
    }

    private ActiveBattleResponse queryWithExactTicket(long userId, String ticketId, Runnable afterStep1Hook) {
        // Step 1: Single primary MVCC lookup across all generations, excluding INIT / COMMIT_ABORTED
        BattleRecordEntity row = primaryRead.findExactByUserAndTicket(userId, ticketId);

        if (afterStep1Hook != null) {
            afterStep1Hook.run();
        }

        if (row != null) {
            return resolveExactSqlRow(userId, ticketId, row);
        }

        // Step 3: Check Redis ticket / handoff marker under current incarnation
        RuntimeIncarnation inc = runtimeMeta.current();
        if (inc.recoveryState() != RecoveryState.OPEN) {
            return recoveringResponse(null, inc.runtimeGeneration(), ticketId);
        }

        var lookup = roomAdapter.lookupTicket(inc, userId, ticketId);
        return switch (lookup.status()) {
            case "RECOVERING" -> recoveringResponse(null, inc.runtimeGeneration(), ticketId);
            case "MATCHING" -> parseMatchingResponse(ticketId, inc.runtimeGeneration(), lookup.payload());
            case "TICKET_BATTLE" -> {
                long battleId = parseBattleIdFromMarker(lookup.payload());
                BattleRecordEntity fresh = primaryRead.findExactByUserAndTicket(userId, ticketId);
                if (fresh != null) {
                    yield resolveExactSqlRow(userId, ticketId, fresh);
                }
                // Unadmitted INIT or pending promotion while no-TTL ticket:battle:{T} marker is live
                yield recoveringResponse(battleId, inc.runtimeGeneration(), ticketId);
            }
            default -> {
                // Final fresh primary READ COMMITTED reread closing create+settle+cleanup window
                BattleRecordEntity finalCheck = primaryRead.findExactByUserAndTicket(userId, ticketId);
                if (finalCheck != null) {
                    yield resolveExactSqlRow(userId, ticketId, finalCheck);
                }
                yield notFoundResponse(ticketId);
            }
        };
    }

    private ActiveBattleResponse resolveExactSqlRow(long userId, String ticketId, BattleRecordEntity row) {
        if (row.getConfirmedAtMs() != null) {
            return confirmedResponse(ticketId, row);
        }

        // row.status is ACTIVE
        RuntimeIncarnation inc = runtimeMeta.current();
        if (inc.recoveryState() != RecoveryState.OPEN
                || !Objects.equals(row.getRuntimeGeneration(), inc.runtimeGeneration())) {
            return recoveringResponse(row.getId(), row.getRuntimeGeneration(), ticketId);
        }

        long gen = inc.runtimeGeneration();
        var loadedOpt = roomAdapter.loadRoom(gen, row.getId());
        if (loadedOpt.isPresent()) {
            var loaded = loadedOpt.get();
            RoomPhase phase = loaded.snapshot().phase();
            if (phase == RoomPhase.READY || phase == RoomPhase.COUNTDOWN || phase == RoomPhase.PLAYING) {
                if (!loaded.admitted()) {
                    var admitRes = roomAdapter.markAdmitted(inc, row.getId());
                    if (!admitRes.allowDelivery()) {
                        return fallbackAfterMissingOrSuppressedRedis(row.getId(), row.getRuntimeGeneration(), ticketId);
                    }
                }
                long nowMs = roomAdapter.readRedisTimeMs();
                WsMessages.RoomStateSnapshotPayload snapDto = snapshotMapper.toViewerSnapshot(
                        loaded.snapshot(), userId, nowMs);
                return new ActiveBattleResponse(
                        ActiveBattleState.ACTIVE_ROOM, row.getId(), gen, ticketId,
                        loaded.snapshot().playlistId(), null, null, snapDto, null
                );
            }
            if (phase == RoomPhase.SETTLING) {
                return settlingResponse(row.getId(), gen, ticketId);
            }
        }

        return fallbackAfterMissingOrSuppressedRedis(row.getId(), row.getRuntimeGeneration(), ticketId);
    }

    private ActiveBattleResponse fallbackAfterMissingOrSuppressedRedis(long battleId, long rowGen, String ticketId) {
        BattleRecordEntity fresh = primaryRead.findByIdFresh(battleId);
        if (fresh != null) {
            if (fresh.getConfirmedAtMs() != null) {
                return confirmedResponse(ticketId, fresh);
            }
            if ("ABORTED".equals(fresh.getStatus())) {
                return notFoundResponse(ticketId);
            }
        }
        return recoveringResponse(battleId, rowGen, ticketId);
    }

    private ActiveBattleResponse queryRecentWithoutTicket(long userId) {
        RuntimeIncarnation inc = runtimeMeta.current();
        if (inc.recoveryState() != RecoveryState.OPEN) {
            return recoveringResponse(null, inc.runtimeGeneration(), null);
        }
        // Probe Redis incarnation health before trusting absence of Redis keys
        var probe = roomAdapter.lookupTicket(inc, userId, "_probe_");
        if ("RECOVERING".equals(probe.status())) {
            return recoveringResponse(null, inc.runtimeGeneration(), null);
        }

        long gen = inc.runtimeGeneration();
        var activeMarkerOpt = sessionRegistry.getActiveRoomMarker(gen, userId);
        if (activeMarkerOpt.isPresent()) {
            long battleId = parseBattleIdFromMarker(activeMarkerOpt.get());
            if (battleId > 0L) {
                var loadedOpt = roomAdapter.loadRoom(gen, battleId);
                if (loadedOpt.isPresent()) {
                    var loaded = loadedOpt.get();
                    RoomPhase phase = loaded.snapshot().phase();
                    if (phase == RoomPhase.READY || phase == RoomPhase.COUNTDOWN || phase == RoomPhase.PLAYING) {
                        if (!loaded.admitted()) {
                            BattleRecordEntity freshSql = primaryRead.findByIdFresh(battleId);
                            if (freshSql != null && freshSql.getConfirmedAtMs() != null) {
                                return confirmedResponse(null, freshSql);
                            }
                            if (freshSql == null || !"ACTIVE".equals(freshSql.getStatus())) {
                                return recoveringResponse(battleId, gen, null);
                            }
                            var admitRes = roomAdapter.markAdmitted(inc, battleId);
                            if (!admitRes.allowDelivery()) {
                                return fallbackAfterMissingOrSuppressedRedis(battleId, gen, null);
                            }
                        }
                        long nowMs = roomAdapter.readRedisTimeMs();
                        return new ActiveBattleResponse(
                                ActiveBattleState.ACTIVE_ROOM, battleId, gen, null,
                                loaded.snapshot().playlistId(), null, null,
                                snapshotMapper.toViewerSnapshot(loaded.snapshot(), userId, nowMs), null
                        );
                    }
                    if (phase == RoomPhase.SETTLING) {
                        return settlingResponse(battleId, gen, null);
                    }
                }
                return fallbackAfterMissingOrSuppressedRedis(battleId, gen, null);
            }
        }

        var queuedRawOpt = sessionRegistry.getMatchTicketRaw(gen, userId);
        if (queuedRawOpt.isPresent()) {
            return parseMatchingResponse(null, gen, queuedRawOpt.get());
        }

        // Strict 10-minute exclusive recent confirmed battle query on primary
        BattleRecordEntity recent = primaryRead.findRecentConfirmedStrict10Min(userId);
        if (recent != null) {
            return confirmedResponse(null, recent);
        }
        return notFoundResponse(null);
    }

    private ActiveBattleResponse parseMatchingResponse(String fallbackTicketId, long gen, String ticketJson) {
        try {
            Map<String, Object> map = objectMapper.readValue(ticketJson, new TypeReference<>() {});
            String tid = map.get("ticketId") != null ? String.valueOf(map.get("ticketId")) : fallbackTicketId;
            Integer plId = map.get("playlistId") instanceof Number n ? n.intValue() : null;
            Long enqueuedAt = map.get("enqueuedAtMs") instanceof Number n ? n.longValue() : null;
            return new ActiveBattleResponse(
                    ActiveBattleState.MATCHING, null, gen, tid, plId, enqueuedAt, null, null, null
            );
        } catch (Exception e) {
            return new ActiveBattleResponse(
                    ActiveBattleState.MATCHING, null, gen, fallbackTicketId, null, null, null, null, null
            );
        }
    }

    private ActiveBattleResponse confirmedResponse(String ticketId, BattleRecordEntity row) {
        return new ActiveBattleResponse(
                ActiveBattleState.CONFIRMED,
                row.getId(),
                row.getRuntimeGeneration(),
                ticketId,
                row.getPlaylistId(),
                null,
                null,
                null,
                snapshotMapper.toGameOverFromRow(row)
        );
    }

    private static ActiveBattleResponse recoveringResponse(Long battleId, Long gen, String ticketId) {
        return new ActiveBattleResponse(
                ActiveBattleState.RECOVERING, battleId, gen, ticketId,
                null, null, RECOVERING_RETRY_AFTER_MS, null, null
        );
    }

    private static ActiveBattleResponse settlingResponse(Long battleId, Long gen, String ticketId) {
        return new ActiveBattleResponse(
                ActiveBattleState.SETTLING, battleId, gen, ticketId,
                null, null, SETTLING_RETRY_AFTER_MS, null, null
        );
    }

    private static ActiveBattleResponse notFoundResponse(String ticketId) {
        return new ActiveBattleResponse(
                ActiveBattleState.NOT_FOUND, null, null, ticketId,
                null, null, null, null, null
        );
    }

    private static long parseBattleIdFromMarker(String marker) {
        if (marker == null || marker.isBlank()) return -1L;
        int sep = marker.indexOf(':');
        String idPart = sep > 0 ? marker.substring(0, sep) : marker;
        try {
            return Long.parseUnsignedLong(idPart);
        } catch (NumberFormatException e) {
            return -1L;
        }
    }
}
