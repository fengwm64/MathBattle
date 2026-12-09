// utils/avatar.js
// Unified preset avatar registry, deterministic avatar resolver, and playful random nickname generator.

const DEFAULT_AVATAR_PATH = "/assets/avatars/avatar-1.png";

const PRESET_AVATARS = [
  { key: "preset:avatar-1", url: "/assets/avatars/avatar-1.png", label: "元气柴柴" },
  { key: "preset:avatar-2", url: "/assets/avatars/avatar-2.png", label: "星光小猫" },
  { key: "preset:avatar-3", url: "/assets/avatars/avatar-3.png", label: "元气熊猫" },
  { key: "preset:avatar-4", url: "/assets/avatars/avatar-4.png", label: "橘子小狐" },
  { key: "preset:avatar-5", url: "/assets/avatars/avatar-5.png", label: "奶糖兔兔" },
  { key: "preset:avatar-6", url: "/assets/avatars/avatar-6.png", label: "智慧猫头鹰" },
  { key: "preset:avatar-7", url: "/assets/avatars/avatar-7.png", label: "蜂蜜小熊" },
  { key: "preset:avatar-8", url: "/assets/avatars/avatar-8.png", label: "极地企鹅" }
];

const PRESET_URL_BY_KEY = PRESET_AVATARS.reduce((acc, item) => {
  acc[item.key] = item.url;
  return acc;
}, {});

const NICKNAME_PREFIXES = [
  "星光", "元气", "晴空", "薄荷", "奶酪",
  "芒果", "云朵", "琥珀", "极光", "青柠",
  "海盐", "珊瑚", "枫叶", "晨曦", "月光",
  "松果", "蓝莓", "柠檬", "微风", "蜜桃"
];

const NICKNAME_NOUNS = [
  "柴柴", "小猫", "熊猫", "小狐", "兔兔",
  "猫头鹰", "小熊", "企鹅", "团子", "布丁",
  "麻薯", "泡芙", "汽水", "少年", "骑士",
  "星辰", "飞鸟", "浪花", "幼鹿", "糖豆"
];

function hashSeed(seed) {
  if (typeof seed === "number" && Number.isFinite(seed)) {
    return Math.abs(Math.trunc(seed));
  }
  const str = String(seed || "");
  let h = 2166136261;
  for (let i = 0; i < str.length; i++) {
    h ^= str.charCodeAt(i);
    h = Math.imul(h, 16777619);
  }
  return h >>> 0;
}

function getFallbackAvatarBySeed(seed) {
  if (seed === undefined || seed === null || seed === "") {
    return DEFAULT_AVATAR_PATH;
  }
  const idx = hashSeed(seed) % PRESET_AVATARS.length;
  return PRESET_AVATARS[idx].url;
}

function extractPresetKeyFromUrl(url) {
  if (!url) return "";
  const trimmed = String(url).trim();
  if (PRESET_URL_BY_KEY[trimmed]) {
    return trimmed;
  }
  const found = PRESET_AVATARS.find((item) => item.url === trimmed);
  return found ? found.key : "";
}

function resolveAvatarUrl(rawUrl, seed) {
  if (typeof rawUrl === "string") {
    const trimmed = rawUrl.trim();
    if (trimmed) {
      if (PRESET_URL_BY_KEY[trimmed]) {
        return PRESET_URL_BY_KEY[trimmed];
      }
      if (trimmed === "/assets/user-avatar.png") {
        return getFallbackAvatarBySeed(seed);
      }
      if (
        trimmed.startsWith("/assets/") ||
        trimmed.startsWith("http://") ||
        trimmed.startsWith("https://") ||
        trimmed.startsWith("wxfile://")
      ) {
        return trimmed;
      }
    }
  }
  return getFallbackAvatarBySeed(seed);
}

function pickRandomPresetAvatar(excludeKeyOrUrl) {
  const excludeKey = extractPresetKeyFromUrl(excludeKeyOrUrl) || String(excludeKeyOrUrl || "").trim();
  const pool = PRESET_AVATARS.filter((item) => item.key !== excludeKey);
  const candidates = pool.length > 0 ? pool : PRESET_AVATARS;
  const pick = candidates[Math.floor(Math.random() * candidates.length)];
  return { ...pick };
}

function generateRandomNickname(excludeName) {
  const excluded = String(excludeName || "").trim();
  for (let i = 0; i < 8; i++) {
    const p = NICKNAME_PREFIXES[Math.floor(Math.random() * NICKNAME_PREFIXES.length)];
    const n = NICKNAME_NOUNS[Math.floor(Math.random() * NICKNAME_NOUNS.length)];
    const candidate = `${p}${n}`;
    if (candidate !== excluded) {
      return candidate;
    }
  }
  return "星光小狐";
}

module.exports = {
  DEFAULT_AVATAR_PATH,
  PRESET_AVATARS,
  resolveAvatarUrl,
  extractPresetKeyFromUrl,
  pickRandomPresetAvatar,
  generateRandomNickname
};
