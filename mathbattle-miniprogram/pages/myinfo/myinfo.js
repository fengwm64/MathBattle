// pages/myinfo/myinfo.js
const battleLogic = require("../../utils/battle-logic.js");
const avatarUtils = require("../../utils/avatar.js");
const soundUtils = require("../../utils/sound.js");
const { getCapsuleHeaderMetrics } = require("../../utils/layout.js");

Page({
  data: {
    userInfo: null,
    isEditing: false,
    newUsername: "",
    tempAvatarUrl: "",
    pendingAvatarFile: null,
    presetAvatars: avatarUtils.PRESET_AVATARS,
    selectedPresetAvatarKey: "",
    soundEnabled: true,
    battleRecords: [],
    currentPage: 1,
    pageSize: 8,
    totalRecords: 0,
    totalPages: 1,
    isLoadingMore: false,
    headerTopPx: 48,
    headerHeightPx: 32,
    headerRightReservePx: 108
  },

  onLoad() {
    this._skipNextShow = true;
    this.setData({
      ...getCapsuleHeaderMetrics(),
      soundEnabled: soundUtils.isEnabled()
    });
    this.loadAll();
  },

  onShow() {
    if (typeof wx !== "undefined" && typeof wx.showTabBar === "function") {
      wx.showTabBar({ animation: false, fail() {} });
    }
    this.setData({ soundEnabled: soundUtils.isEnabled() });
    if (this._skipNextShow) {
      this._skipNextShow = false;
      return;
    }
    this.loadAll();
  },

  toggleSound() {
    const next = soundUtils.toggle();
    this.setData({ soundEnabled: next });
    if (next) {
      soundUtils.play("tap");
    }
    wx.showToast({
      title: next ? "音效已开启" : "音效已静音",
      icon: "none",
      duration: 1200
    });
  },

  onReachBottom() {
    this.loadMoreRecords();
  },

  async loadAll() {
    const app = getApp();
    const { accessToken } = app.storage.getTokens();
    if (!accessToken) {
      wx.showToast({ title: "请先登录", icon: "none" });
      return;
    }
    this.setData({ currentPage: 1 });
    await Promise.all([this.getUserProfile(), this.getBattleRecords(1, false)]);
  },

  async getUserProfile() {
    const app = getApp();
    try {
      const profile = await app.api.getProfile();
      app.storage.setUserProfile(profile);
      app.globalData.userProfile = profile;
      const seed = profile.userId || profile.username || "self";
      const resolvedAvatarUrl = avatarUtils.resolveAvatarUrl(profile.avatarUrl, seed);
      const currentPresetKey = avatarUtils.extractPresetKeyFromUrl(profile.avatarUrl);
      this.setData({
        userInfo: {
          ...profile,
          avatarUrl: resolvedAvatarUrl,
          ratingRounded: Math.round(Number(profile.rating || 1500))
        },
        newUsername: profile.username || "",
        selectedPresetAvatarKey: currentPresetKey
      });
    } catch (err) {
      wx.showToast({ title: err.message || "获取个人信息失败", icon: "none" });
    }
  },

  toggleEdit() {
    soundUtils.play("tap");
    const next = !this.data.isEditing;
    const currentUrl = this.data.userInfo && this.data.userInfo.avatarUrl;
    this.setData({
      isEditing: next,
      newUsername: (this.data.userInfo && this.data.userInfo.username) || "",
      tempAvatarUrl: "",
      pendingAvatarFile: null,
      selectedPresetAvatarKey: next ? avatarUtils.extractPresetKeyFromUrl(currentUrl) : ""
    });
  },

  onUsernameInput(e) {
    this.setData({ newUsername: e.detail.value });
  },

  randomizeNickname() {
    soundUtils.play("tap");
    const nextName = avatarUtils.generateRandomNickname(this.data.newUsername);
    this.setData({ newUsername: nextName });
  },

  selectPresetAvatar(e) {
    const key = e.currentTarget.dataset.key;
    const url = e.currentTarget.dataset.url;
    if (!key || !url) return;
    soundUtils.play("tap");
    this.setData({
      selectedPresetAvatarKey: key,
      tempAvatarUrl: url,
      pendingAvatarFile: null
    });
  },

  randomizeAvatar() {
    soundUtils.play("tap");
    const cur =
      this.data.selectedPresetAvatarKey ||
      this.data.tempAvatarUrl ||
      (this.data.userInfo && this.data.userInfo.avatarUrl) ||
      "";
    const picked = avatarUtils.pickRandomPresetAvatar(cur);
    this.setData({
      selectedPresetAvatarKey: picked.key,
      tempAvatarUrl: picked.url,
      pendingAvatarFile: null
    });
  },

  chooseAvatar() {
    wx.chooseMedia({
      count: 1,
      mediaType: ["image"],
      sizeType: ["compressed"],
      sourceType: ["album", "camera"],
      success: (res) => {
        const file = res && res.tempFiles && res.tempFiles[0];
        if (!file) return;
        const lower = String(file.tempFilePath || "").toLowerCase();
        const contentType = lower.endsWith(".png")
          ? "image/png"
          : lower.endsWith(".webp")
            ? "image/webp"
            : "image/jpeg";
        this.setData({
          tempAvatarUrl: file.tempFilePath,
          selectedPresetAvatarKey: "",
          pendingAvatarFile: {
            tempFilePath: file.tempFilePath,
            size: file.size || 1024,
            contentType
          }
        });
      },
      fail: () => {
        // User canceled selection
      }
    });
  },

  async saveUserInfo() {
    const app = getApp();
    const trimmedName = (this.data.newUsername || "").trim();
    if (!trimmedName || trimmedName.length < 2) {
      wx.showToast({ title: "用户名至少2个字符", icon: "none" });
      return;
    }

    const payload = {};
    if (this.data.userInfo && trimmedName !== this.data.userInfo.username) {
      payload.username = trimmedName;
    }

    const currentPresetKey = avatarUtils.extractPresetKeyFromUrl(
      this.data.userInfo && this.data.userInfo.avatarUrl
    );
    const chosenPresetKey =
      !this.data.pendingAvatarFile &&
      this.data.selectedPresetAvatarKey &&
      this.data.selectedPresetAvatarKey !== currentPresetKey
        ? this.data.selectedPresetAvatarKey
        : "";

    let loadingVisible = true;
    const hideLoadingOnce = () => {
      if (loadingVisible) {
        loadingVisible = false;
        wx.hideLoading();
      }
    };
    wx.showLoading({ title: "保存中..." });
    try {
      if (this.data.pendingAvatarFile) {
        const uploaded = await app.api.uploadAvatarDirect(
          this.data.pendingAvatarFile.tempFilePath,
          this.data.pendingAvatarFile.contentType,
          this.data.pendingAvatarFile.size
        );
        payload.avatarKey = uploaded.objectKey;
      } else if (chosenPresetKey) {
        payload.avatarKey = chosenPresetKey;
      }

      if (Object.keys(payload).length === 0) {
        hideLoadingOnce();
        this.toggleEdit();
        return;
      }

      const updatedProfile = await app.api.updateProfile(payload);
      app.storage.setUserProfile(updatedProfile);
      app.globalData.userProfile = updatedProfile;
      app.globalData.userInfoUpdated = true;

      const resolvedAvatarUrl = avatarUtils.resolveAvatarUrl(
        updatedProfile.avatarUrl,
        updatedProfile.userId || updatedProfile.username || "self"
      );

      this.setData({
        userInfo: {
          ...updatedProfile,
          avatarUrl: resolvedAvatarUrl,
          ratingRounded: Math.round(Number(updatedProfile.rating || 1500))
        },
        isEditing: false,
        tempAvatarUrl: "",
        pendingAvatarFile: null,
        selectedPresetAvatarKey: avatarUtils.extractPresetKeyFromUrl(resolvedAvatarUrl)
      });
      hideLoadingOnce();
      soundUtils.play("correct");
      wx.showToast({ title: "保存成功", icon: "success" });
    } catch (err) {
      hideLoadingOnce();
      wx.showToast({ title: err.message || "保存失败", icon: "none" });
    } finally {
      hideLoadingOnce();
    }
  },

  async getBattleRecords(page = 1, append = false) {
    const app = getApp();
    try {
      const raw = await app.api.getHistory(page, this.data.pageSize);
      const paged = battleLogic.normalizePagination(raw);

      const formatted = paged.items.map((item) => {
        const delta = Number(item.ratingDelta || 0);
        const deltaText = delta === 0 ? "0" : delta > 0 ? `+${delta.toFixed(1)}` : delta.toFixed(1);
        const resultLabelMap = {
          WIN: "胜利",
          LOSE: "失败",
          ABORTED: "已取消",
          NO_CONTEST: "无效局"
        };
        const resultClassMap = {
          WIN: "win",
          LOSE: "lose"
        };
        return {
          ...item,
          opponentAvatarUrl: avatarUtils.resolveAvatarUrl(
            item.opponentAvatarUrl,
            item.opponentId || item.battleId || item.opponentUsername
          ),
          finishedDisplay: item.finishedAt ? String(item.finishedAt).replace("T", " ").slice(0, 16) : "",
          resultLabel: resultLabelMap[item.result] || "平局",
          resultClass: resultClassMap[item.result] || "draw",
          deltaText
        };
      });

      this.setData({
        battleRecords: append ? [...this.data.battleRecords, ...formatted] : formatted,
        currentPage: paged.page,
        totalRecords: paged.total,
        totalPages: paged.totalPages
      });
    } catch (err) {
      wx.showToast({ title: err.message || "获取战绩失败", icon: "none" });
    }
  },

  async loadMoreRecords() {
    if (this.data.isLoadingMore || this.data.currentPage >= this.data.totalPages) {
      return;
    }
    this.setData({ isLoadingMore: true });
    try {
      await this.getBattleRecords(this.data.currentPage + 1, true);
    } finally {
      this.setData({ isLoadingMore: false });
    }
  }
});
