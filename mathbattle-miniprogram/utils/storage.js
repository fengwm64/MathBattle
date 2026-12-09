// utils/storage.js
// Unified local storage manager replacing fragmented legacy storage keys.

const KEYS = {
  ACCESS_TOKEN: "mb_access_token",
  REFRESH_TOKEN: "mb_refresh_token",
  USER_PROFILE: "mb_user_profile",
  CURRENT_TIER_ID: "mb_current_tier_id",
  MODEL_META: "mb_model_meta",
  SCRATCHPAD_BTN_POS: "mb_scratchpad_btn_pos",
  SOUND_ENABLED: "mb_sound_enabled"
};

function getTokens() {
  return {
    accessToken: wx.getStorageSync(KEYS.ACCESS_TOKEN) || "",
    refreshToken: wx.getStorageSync(KEYS.REFRESH_TOKEN) || ""
  };
}

function setTokens(tokens) {
  if (!tokens) return;
  if (tokens.accessToken !== undefined) {
    wx.setStorageSync(KEYS.ACCESS_TOKEN, tokens.accessToken || "");
  }
  if (tokens.refreshToken !== undefined) {
    wx.setStorageSync(KEYS.REFRESH_TOKEN, tokens.refreshToken || "");
  }
}

function clearAuth() {
  wx.removeStorageSync(KEYS.ACCESS_TOKEN);
  wx.removeStorageSync(KEYS.REFRESH_TOKEN);
  wx.removeStorageSync(KEYS.USER_PROFILE);
}

function getUserProfile() {
  const val = wx.getStorageSync(KEYS.USER_PROFILE);
  return val && typeof val === "object" ? val : null;
}

function setUserProfile(profile) {
  if (profile) {
    wx.setStorageSync(KEYS.USER_PROFILE, profile);
  }
}

function getCurrentTierId() {
  const val = wx.getStorageSync(KEYS.CURRENT_TIER_ID);
  const parsed = Number(val);
  return Number.isInteger(parsed) && parsed >= 1 && parsed <= 8 ? parsed : null;
}

function setCurrentTierId(tierId) {
  const parsed = Number(tierId);
  if (Number.isInteger(parsed) && parsed >= 1 && parsed <= 8) {
    wx.setStorageSync(KEYS.CURRENT_TIER_ID, parsed);
  }
}

function getModelMeta() {
  const val = wx.getStorageSync(KEYS.MODEL_META);
  return val && typeof val === "object" ? val : null;
}

function setModelMeta(meta) {
  if (meta) {
    wx.setStorageSync(KEYS.MODEL_META, meta);
  }
}

function clearModelMeta() {
  wx.removeStorageSync(KEYS.MODEL_META);
}

function getScratchpadBtnPos() {
  const val = wx.getStorageSync(KEYS.SCRATCHPAD_BTN_POS);
  return val && typeof val.x === "number" && typeof val.y === "number" ? val : null;
}

function setScratchpadBtnPos(x, y) {
  wx.setStorageSync(KEYS.SCRATCHPAD_BTN_POS, { x, y });
}

function getSoundEnabled() {
  if (typeof wx === "undefined" || typeof wx.getStorageSync !== "function") {
    return true;
  }
  try {
    const val = wx.getStorageSync(KEYS.SOUND_ENABLED);
    if (val === false || val === "0" || val === 0) {
      return false;
    }
    return true;
  } catch (e) {
    return true;
  }
}

function setSoundEnabled(enabled) {
  const flag = Boolean(enabled);
  if (typeof wx !== "undefined" && typeof wx.setStorageSync === "function") {
    try {
      wx.setStorageSync(KEYS.SOUND_ENABLED, flag);
    } catch (e) {
      // Ignore storage errors
    }
  }
  return flag;
}

module.exports = {
  KEYS,
  getTokens,
  setTokens,
  clearAuth,
  getUserProfile,
  setUserProfile,
  getCurrentTierId,
  setCurrentTierId,
  getModelMeta,
  setModelMeta,
  clearModelMeta,
  getScratchpadBtnPos,
  setScratchpadBtnPos,
  getSoundEnabled,
  setSoundEnabled
};
