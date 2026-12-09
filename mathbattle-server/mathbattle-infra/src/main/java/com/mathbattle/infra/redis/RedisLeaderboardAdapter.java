package com.mathbattle.infra.redis;

import com.mathbattle.domain.port.LeaderboardPort;
import com.mathbattle.domain.port.ObjectStoragePort;
import com.mathbattle.domain.port.UserRepositoryPort;
import com.mathbattle.domain.user.DefaultIdentityPolicy;
import com.mathbattle.domain.user.UserProfile;
import com.mathbattle.domain.user.UserRatingState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
public class RedisLeaderboardAdapter implements LeaderboardPort {
    private static final Logger log = LoggerFactory.getLogger(RedisLeaderboardAdapter.class);
    private static final String LB_ZSET_KEY = "mb:lb:global:rating";
    private static final String LB_REV_KEY = "mb:lb:global:rev";
    private static final long TIEBREAK_EPOCH_BASE_SEC = 1_700_000_000L;
    private static final long TIEBREAK_MAX_OFFSET = 9_999_999_999L;
    private static final long SCORE_MULTIPLIER = 10_000_000_000L;

    private final StringRedisTemplate redis;
    private final DefaultRedisScript<Long> lbUpsertScript;
    private final UserRepositoryPort userRepo;
    private final ObjectStoragePort objectStorage;
    private final AtomicBoolean ready = new AtomicBoolean(false);

    public RedisLeaderboardAdapter(
            StringRedisTemplate redis,
            DefaultRedisScript<Long> lbUpsertIfNewerScript,
            UserRepositoryPort userRepo,
            ObjectStoragePort objectStorage
    ) {
        this.redis = redis;
        this.lbUpsertScript = lbUpsertIfNewerScript;
        this.userRepo = userRepo;
        this.objectStorage = objectStorage;
    }

    public void rebuildFromMySql() {
        ready.set(false);
        List<UserRatingState> users = userRepo.listAllUsersForLeaderboard();
        for (UserRatingState u : users) {
            Instant ts = u.lastRankedAtEpochMs() != null
                    ? Instant.ofEpochMilli(u.lastRankedAtEpochMs())
                    : Instant.ofEpochSecond(TIEBREAK_EPOCH_BASE_SEC);
            upsertIfNewer(u.userId(), u.rating(), u.ratingRevision(), ts);
        }
        ready.set(true);
        log.info("Leaderboard baseline synchronized with {} users from MySQL", users.size());
    }

    @Override
    public void upsertIfNewer(long userId, double rating, long ratingRevision, Instant lastRankedAt) {
        long compositeScore = encodeCompositeScore(rating, lastRankedAt);
        redis.execute(
                lbUpsertScript,
                List.of(LB_ZSET_KEY, LB_REV_KEY),
                String.valueOf(userId),
                String.valueOf(compositeScore),
                Long.toUnsignedString(ratingRevision)
        );
    }

    @Override
    public UserRankSummary getUserRank(long userId) {
        if (!ready.get()) {
            return new UserRankSummary(0, 0, 0.0, 0);
        }
        Long total = redis.opsForZSet().zCard(LB_ZSET_KEY);
        if (total == null || total == 0) {
            return new UserRankSummary(0, 0, 0.0, 0);
        }
        Long zeroBasedRank = redis.opsForZSet().reverseRank(LB_ZSET_KEY, String.valueOf(userId));
        if (zeroBasedRank == null) {
            return new UserRankSummary(total + 1, total, 0.0, 0);
        }
        long rank = zeroBasedRank + 1;
        double percentile = total == 1
                ? 100.0
                : Math.round(((total - rank) * 1000.0) / total) / 10.0;
        int starLevel = computeStarLevel(percentile);
        return new UserRankSummary(rank, total, percentile, starLevel);
    }

    @Override
    public List<LeaderboardEntry> getTopGlobal(int limit) {
        if (!ready.get()) {
            return List.of();
        }
        Set<ZSetOperations.TypedTuple<String>> tuples =
                redis.opsForZSet().reverseRangeWithScores(LB_ZSET_KEY, 0, limit - 1L);
        if (tuples == null || tuples.isEmpty()) {
            return List.of();
        }
        List<LeaderboardEntry> entries = new ArrayList<>(tuples.size());
        long rank = 1;
        for (ZSetOperations.TypedTuple<String> t : tuples) {
            if (t.getValue() == null) {
                continue;
            }
            long uid = Long.parseLong(t.getValue());
            Optional<UserProfile> userOpt = userRepo.findById(uid);
            if (userOpt.isPresent()) {
                UserProfile p = userOpt.get();
                String avatarUrl = DefaultIdentityPolicy.resolveAvatarUrlOrSeed(
                        p.avatarKey(), uid, objectStorage);
                entries.add(new LeaderboardEntry(
                        rank,
                        uid,
                        p.username(),
                        avatarUrl,
                        p.ratingState().rating(),
                        p.ratingState().winGames(),
                        p.ratingState().totalGames()
                ));
            } else {
                double approxRating = t.getScore() != null ? (t.getScore() / (double) SCORE_MULTIPLIER) : 1500.0;
                entries.add(new LeaderboardEntry(
                        rank, uid, "玩家" + uid, DefaultIdentityPolicy.avatarPathForSeed(uid), approxRating, 0, 0));
            }
            rank++;
        }
        return entries;
    }

    @Override
    public boolean isReady() {
        return ready.get();
    }

    public static long encodeCompositeScore(double rating, Instant lastRankedAt) {
        long clampedRating = Math.max(0L, Math.min(9000L, Math.round(rating)));
        long epochSec = lastRankedAt != null ? lastRankedAt.getEpochSecond() : TIEBREAK_EPOCH_BASE_SEC;
        long relativeSec = Math.max(0L, Math.min(TIEBREAK_MAX_OFFSET, epochSec - TIEBREAK_EPOCH_BASE_SEC));
        return clampedRating * SCORE_MULTIPLIER + (TIEBREAK_MAX_OFFSET - relativeSec);
    }

    public static int computeStarLevel(double percentile0To100) {
        if (percentile0To100 >= 90.0) return 5;
        if (percentile0To100 >= 70.0) return 4;
        if (percentile0To100 >= 50.0) return 3;
        if (percentile0To100 >= 30.0) return 2;
        if (percentile0To100 >= 10.0) return 1;
        return 0;
    }
}
