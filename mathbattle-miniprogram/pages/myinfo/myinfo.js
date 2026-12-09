// pages/myinfo/myinfo.js
const battleLogic = require("../../utils/battle-logic.js");
const { getCapsuleHeaderMetrics } = require("../../utils/layout.js");

Page({
  data: {
    userInfo: null,
    isEditing: false,
    newUsername: "",
    tempAvatarUrl: "",
    pendingAvatarFile: null,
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
    this.setData(getCapsuleHeaderMetrics());
    this.loadAll();
  },

  onShow() {
    if (this._skipNextShow) {
      this._skipNextShow = false;
      return;
    }
    this.loadAll();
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
      this.setData({
        userInfo: {
          ...profile,
          ratingRounded: Math.round(Number(profile.rating || 1500))
        },
        newUsername: profile.username || ""
      });
    } catch (err) {
      wx.showToast({ title: err.message || "获取个人信息失败", icon: "none" });
    }
  },

  toggleEdit() {
    const next = !this.data.isEditing;
    this.setData({
      isEditing: next,
      newUsername: (this.data.userInfo && this.data.userInfo.username) || "",
      tempAvatarUrl: "",
      pendingAvatarFile: null
    });
  },

  onUsernameInput(e) {
    this.setData({ newUsername: e.detail.value });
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
      }

      if (Object.keys(payload).length === 0) {
        this.toggleEdit();
        return;
      }

      const updatedProfile = await app.api.updateProfile(payload);
      app.storage.setUserProfile(updatedProfile);
      app.globalData.userProfile = updatedProfile;
      app.globalData.userInfoUpdated = true;

      this.setData({
        userInfo: {
          ...updatedProfile,
          ratingRounded: Math.round(Number(updatedProfile.rating || 1500))
        },
        isEditing: false,
        tempAvatarUrl: "",
        pendingAvatarFile: null
      });
      hideLoadingOnce();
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
