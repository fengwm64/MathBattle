package com.mathbattle.infra.battle;

import com.mathbattle.infra.persistence.entity.BattleRecordEntity;
import com.mathbattle.infra.persistence.mapper.BattleRecordMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Isolated Spring bean executing fresh READ_COMMITTED primary reads outside any Redis call.
 * Prevents InnoDB REPEATABLE READ stale snapshots across post-Redis rereads.
 */
@Component
public class BattleActivePrimaryReadHelper {
    private final BattleRecordMapper battleMapper;

    public BattleActivePrimaryReadHelper(BattleRecordMapper battleMapper) {
        this.battleMapper = battleMapper;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED, readOnly = true)
    public BattleRecordEntity findExactByUserAndTicket(long userId, String ticketId) {
        return battleMapper.findExactByUserAndTicket(userId, ticketId);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED, readOnly = true)
    public BattleRecordEntity findByIdFresh(long battleId) {
        return battleMapper.selectById(battleId);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED, readOnly = true)
    public BattleRecordEntity findRecentConfirmedStrict10Min(long userId) {
        return battleMapper.findRecentConfirmedStrict10Min(userId);
    }
}
