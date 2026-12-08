package com.mathbattle.infra.battle;

public final class RedisKeys {
    private RedisKeys() {
    }

    public static final String RUNTIME_META = "mb:runtime:meta";

    public static String genPrefix(long gen) {
        return "mb:g" + gen;
    }

    public static String noop(long gen) {
        return genPrefix(gen) + ":noop";
    }

    public static String sessSeq(long gen) {
        return genPrefix(gen) + ":seq:sess_gen";
    }

    public static String capSeq(long gen) {
        return genPrefix(gen) + ":seq:cap_rev";
    }

    public static String sessInfo(long gen, long userId) {
        return genPrefix(gen) + ":user:sess_info:" + userId;
    }

    public static String activeRoom(long gen, long userId) {
        return genPrefix(gen) + ":user:active_room:" + userId;
    }

    public static String matchTicket(long gen, long userId) {
        return genPrefix(gen) + ":match:ticket:" + userId;
    }

    public static String matchQueue(long gen, int playlistId) {
        return genPrefix(gen) + ":match:queue:" + playlistId;
    }

    public static String matchLease(long gen, int playlistId) {
        return genPrefix(gen) + ":match:lease:" + playlistId;
    }

    public static String matchReceipt(long gen, String attemptId) {
        return genPrefix(gen) + ":match:receipt:" + attemptId;
    }

    public static String ticketBattle(long gen, String ticketId) {
        return genPrefix(gen) + ":ticket:battle:" + ticketId;
    }

    public static String activeRoomSet(long gen) {
        return genPrefix(gen) + ":rooms:active_set";
    }

    public static String roomHash(long gen, long battleId) {
        return genPrefix(gen) + ":room:hash:" + battleId;
    }

    public static String roomAck(long gen, long battleId) {
        return genPrefix(gen) + ":room:ack:" + battleId;
    }

    public static String timers(long gen) {
        return genPrefix(gen) + ":timers";
    }

    public static String settlementPending(long gen) {
        return genPrefix(gen) + ":settlement:pending";
    }

    public static String wsNodeChannel(String nodeId) {
        return "mb:ws:node:" + nodeId;
    }
}
