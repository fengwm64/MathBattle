package com.mathbattle.domain.user;

import com.mathbattle.domain.port.ObjectStoragePort;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class DefaultIdentityPolicy {
    public static final int PRESET_AVATAR_COUNT = 8;
    private static final Pattern PRESET_KEY_PATTERN = Pattern.compile("^preset:avatar-([1-8])$");

    private static final List<String> PREFIXES = List.of(
            "星光", "元气", "晴空", "薄荷", "奶酪",
            "芒果", "云朵", "琥珀", "极光", "青柠",
            "海盐", "珊瑚", "枫叶", "晨曦", "月光",
            "松果", "蓝莓", "柠檬", "微风", "蜜桃"
    );

    private static final List<String> NOUNS = List.of(
            "柴柴", "小猫", "熊猫", "小狐", "兔兔",
            "猫头鹰", "小熊", "企鹅", "团子", "布丁",
            "麻薯", "泡芙", "汽水", "少年", "骑士",
            "星辰", "飞鸟", "浪花", "幼鹿", "糖豆"
    );

    private DefaultIdentityPolicy() {
    }

    public static boolean isPresetAvatarKey(String avatarKey) {
        if (avatarKey == null) {
            return false;
        }
        return PRESET_KEY_PATTERN.matcher(avatarKey.trim()).matches();
    }

    public static String toClientAvatarPath(String presetKey) {
        if (presetKey == null) {
            return "";
        }
        Matcher matcher = PRESET_KEY_PATTERN.matcher(presetKey.trim());
        if (!matcher.matches()) {
            return "";
        }
        return "/assets/avatars/avatar-" + matcher.group(1) + ".png";
    }

    public static String randomPresetAvatarKey() {
        int idx = ThreadLocalRandom.current().nextInt(PRESET_AVATAR_COUNT) + 1;
        return "preset:avatar-" + idx;
    }

    public static String presetAvatarKeyForSeed(long seed) {
        int idx = Math.floorMod(seed, PRESET_AVATAR_COUNT) + 1;
        return "preset:avatar-" + idx;
    }

    public static String avatarPathForSeed(long seed) {
        int idx = Math.floorMod(seed, PRESET_AVATAR_COUNT) + 1;
        return "/assets/avatars/avatar-" + idx + ".png";
    }

    public static String resolveAvatarUrl(String avatarKey, ObjectStoragePort objectStorage) {
        if (avatarKey == null || avatarKey.isBlank()) {
            return "";
        }
        String trimmed = avatarKey.trim();
        if (isPresetAvatarKey(trimmed)) {
            return toClientAvatarPath(trimmed);
        }
        return objectStorage.resolveObjectUrl(trimmed);
    }

    public static String resolveAvatarUrlOrSeed(String avatarKey, long seed, ObjectStoragePort objectStorage) {
        String resolved = resolveAvatarUrl(avatarKey, objectStorage);
        return resolved.isBlank() ? avatarPathForSeed(seed) : resolved;
    }

    public static String randomNickname() {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        String prefix = PREFIXES.get(rnd.nextInt(PREFIXES.size()));
        String noun = NOUNS.get(rnd.nextInt(NOUNS.size()));
        return prefix + noun;
    }

    public static boolean isLegacyDefaultName(String username) {
        if (username == null || username.isBlank()) {
            return true;
        }
        String trimmed = username.trim();
        return "口算选手".equals(trimmed)
                || "小小数学家".equals(trimmed)
                || trimmed.startsWith("小小数学家_");
    }
}
