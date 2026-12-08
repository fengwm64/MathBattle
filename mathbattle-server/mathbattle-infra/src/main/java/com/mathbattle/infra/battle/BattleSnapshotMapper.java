package com.mathbattle.infra.battle;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mathbattle.domain.battle.BattleRoomFsm;
import com.mathbattle.domain.battle.RoomPhase;
import com.mathbattle.domain.battle.RoomPlayerState;
import com.mathbattle.domain.battle.RoomSnapshot;
import com.mathbattle.domain.port.CatalogRepositoryPort;
import com.mathbattle.domain.question.GeneratedQuestion;
import com.mathbattle.domain.question.ModeSpec;
import com.mathbattle.infra.persistence.entity.BattleRecordEntity;
import com.mathbattle.protocol.rest.GameAndErrorbookDtos;
import com.mathbattle.protocol.ws.WsMessages;
import org.springframework.stereotype.Component;

import java.util.stream.Collectors;

@Component
public class BattleSnapshotMapper {
    private final CatalogRepositoryPort catalogRepo;
    private final ObjectMapper objectMapper;

    public BattleSnapshotMapper(CatalogRepositoryPort catalogRepo, ObjectMapper objectMapper) {
        this.catalogRepo = catalogRepo;
        this.objectMapper = objectMapper;
    }

    public WsMessages.RoomStateSnapshotPayload toViewerSnapshot(RoomSnapshot s, long viewerUserId, long serverTimeMs) {
        boolean viewerIsP1 = s.p1().userId() == viewerUserId;
        RoomPlayerState self = viewerIsP1 ? s.p1() : s.p2();
        RoomPlayerState opp = viewerIsP1 ? s.p2() : s.p1();

        GameAndErrorbookDtos.PracticeQuestionDto currentQ = null;
        if (s.phase() == RoomPhase.PLAYING
                && self.currentQuestionIndex() >= 1
                && self.currentQuestionIndex() <= s.questions().size()) {
            GeneratedQuestion q = s.questions().get(self.currentQuestionIndex() - 1);
            String modeName = catalogRepo.findModeById(q.modeId()).map(ModeSpec::modeName).orElse("口算");
            currentQ = new GameAndErrorbookDtos.PracticeQuestionDto(
                    q.questionIndex(),
                    q.modeId(),
                    modeName,
                    q.prompt(),
                    new GameAndErrorbookDtos.AnswerSpecDto(
                            q.answerSpec().format().name(),
                            q.answerSpec().inputHint().name(),
                            q.answerSpec().maxLength(),
                            q.answerSpec().fixedWidth(),
                            q.answerSpec().requireReduced(),
                            q.answerSpec().allowedChars(),
                            q.answerSpec().requiredCapabilities().stream().map(Enum::name).collect(Collectors.toUnmodifiableSet())
                    ),
                    q.pedagogicalFingerprint(),
                    q.skillTag()
            );
        }

        long phaseDeadlineMs = switch (s.phase()) {
            case READY -> s.readyDeadlineMs();
            case COUNTDOWN -> s.countdownEndMs();
            case PLAYING -> s.matchDeadlineMs();
            case SETTLING, CONFIRMED, ABORTED -> s.finishedAtMs();
        };

        return new WsMessages.RoomStateSnapshotPayload(
                s.battleId(),
                s.runtimeGeneration(),
                s.roomVersion(),
                s.phase().name(),
                s.rated(),
                s.battleType().name(),
                s.questions().size(),
                serverTimeMs,
                phaseDeadlineMs,
                toProgressDto(self),
                toProgressDto(opp),
                currentQ
        );
    }

    private static WsMessages.PlayerProgressDto toProgressDto(RoomPlayerState p) {
        return new WsMessages.PlayerProgressDto(
                p.userId(),
                p.username(),
                p.avatarUrl(),
                p.rating(),
                p.ready(),
                p.connected(),
                p.currentQuestionIndex(),
                p.score(),
                p.combo(),
                p.cooldownUntilMs()
        );
    }

    public WsMessages.GameOverPayload toGameOverFromRow(BattleRecordEntity r) {
        return new WsMessages.GameOverPayload(
                r.getId(),
                r.getRuntimeGeneration(),
                r.getStatus(),
                r.getFinishReason(),
                Boolean.TRUE.equals(r.getIsRated()),
                r.getConfirmedAtMs(),
                r.getWinnerId(),
                r.getPlayer1Score() != null ? r.getPlayer1Score() : 0,
                r.getPlayer2Score() != null ? r.getPlayer2Score() : 0,
                r.getP1RatingDelta() != null ? r.getP1RatingDelta().doubleValue() : 0.0,
                r.getP2RatingDelta() != null ? r.getP2RatingDelta().doubleValue() : 0.0,
                r.getPlayer1Id(),
                r.getPlayer2Id()
        );
    }

    public <T> String serializeEnvelope(
            WsMessages.WsMessageType type,
            Long battleId,
            Long runtimeGen,
            String roomVersion,
            String actionId,
            long timestamp,
            T payload
    ) {
        try {
            return objectMapper.writeValueAsString(
                    new WsMessages.WsEnvelope<>(type, battleId, runtimeGen, roomVersion, actionId, timestamp, payload)
            );
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize WS envelope type=" + type, e);
        }
    }

    public String serializePayload(Object payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize WS payload", e);
        }
    }

    public boolean isBotBattle(RoomSnapshot s) {
        return s.p2().userId() == BattleRoomFsm.BOT_USER_ID;
    }
}
