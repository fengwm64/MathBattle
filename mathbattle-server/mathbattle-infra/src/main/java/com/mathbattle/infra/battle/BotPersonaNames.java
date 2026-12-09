package com.mathbattle.infra.battle;

/**
 * Provides deterministic, natural player-style opponent names when an automated fallback player joins.
 */
public final class BotPersonaNames {
    private static final String[] POOL = {
            "清风徐来",
            "星河微光",
            "糯米团子",
            "白茶清欢",
            "南风知意",
            "半夏时光",
            "沐光而行",
            "朝暮辰星"
    };

    private BotPersonaNames() {
    }

    public static String forBattleId(long battleId) {
        return POOL[(int) Math.floorMod(battleId, POOL.length)];
    }
}
