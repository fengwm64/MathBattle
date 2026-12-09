// pages/home/home.js
const battleLogic = require("../../utils/battle-logic.js");
const avatarUtils = require("../../utils/avatar.js");
const soundUtils = require("../../utils/sound.js");
const { getCapsuleHeaderMetrics } = require("../../utils/layout.js");

Page({
  data: {
    userInfo: {
      username: "",
      rating: 1500,
      wins: 0,
      winRate: "0%",
      avatarUrl: "/assets/avatars/avatar-1.png",
      totalGames: 0,
      rank: 0,
      totalPlayers: 0,
      percentile: 0
    },
    soundEnabled: true,
    currentStar: 0,
    currentTierName: "未设置",
    currentTierId: 1,
    currentTierIndex: 0,
    tierOptions: [],
    tiersData: [],
    rankedPlaylists: [],
    practiceModes: [],
    startButtonActive: false,
    practiceButtonActive: false,
    loginFailed: false,
    isLoggedIn: false,
    isPhoneDevice: true,
    serverHealthError: false,
    headerTopPx: 48,
    headerHeightPx: 32,
    headerRightReservePx: 108,
    practiceSwiperIndex: 0,

    showLeaderboard: false,
    leaderboardLoading: false,
    leaderboardData: null
  },

  onLoad() {
    this._hasInitialized = false;
    this.setData({ soundEnabled: soundUtils.isEnabled() });
    this.detectDevice();
    this.bootstrapHome();
  },

  onShow() {
    if (typeof wx !== "undefined" && typeof wx.showTabBar === "function") {
      wx.showTabBar({ animation: false, fail() {} });
    }
    this.setData({ soundEnabled: soundUtils.isEnabled() });
    const app = getApp();
    if (!this._hasInitialized || !this.data.isLoggedIn) {
      return;
    }
    if (app.globalData && app.globalData.userInfoUpdated) {
      app.globalData.userInfoUpdated = false;
      this.refreshStatsAndProfile();
    }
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

  detectDevice() {
    const headerMetrics = getCapsuleHeaderMetrics();
    try {
      const deviceInfo = typeof wx.getDeviceInfo === "function" ? wx.getDeviceInfo() : {};
      const platform = String(deviceInfo.platform || "").toLowerCase();
      const model = String(deviceInfo.model || "");
      const isPC =
        platform === "windows" ||
        platform === "mac" ||
        model.includes("PC") ||
        model.includes("Windows") ||
        model.includes("Mac");
      this.setData({ isPhoneDevice: !isPC, ...headerMetrics });
    } catch (e) {
      this.setData({ isPhoneDevice: true, ...headerMetrics });
    }
  },

  async bootstrapHome() {
    const app = getApp();
    let loadingVisible = true;
    const hideLoadingOnce = () => {
      if (loadingVisible) {
        loadingVisible = false;
        wx.hideLoading();
      }
    };
    wx.showLoading({ title: "连接服务器..." });
    try {
      const healthy = await app.api.checkHealth();
      if (!healthy) {
        this.setData({ serverHealthError: true });
        hideLoadingOnce();
        return;
      }
      const loginResp = await this.performLogin();
      await Promise.all([this.loadCatalog(), this.refreshStatsAndProfile()]);
      this._hasInitialized = true;
      hideLoadingOnce();
      wx.showToast({
        title: loginResp.newUser ? "欢迎加入数学战场！" : "欢迎回到数学战场！",
        icon: "none",
        duration: 2000
      });
      await this.checkPendingActiveBattle();
    } catch (err) {
      console.error("首页初始化失败:", err);
      hideLoadingOnce();
      if (!this.data.isLoggedIn) {
        this.setData({ loginFailed: true });
      }
      wx.showToast({
        title: err.message || "加载失败，请重试",
        icon: "none",
        duration: 2500
      });
    } finally {
      hideLoadingOnce();
    }
  },

  wxLoginCode() {
    return new Promise((resolve, reject) => {
      wx.login({
        timeout: 10000,
        success: (res) => {
          if (res.code) resolve(res.code);
          else reject(new Error(res.errMsg || "未获取到登录 code"));
        },
        fail: (err) => reject(new Error(err.errMsg || "微信登录失败"))
      });
    });
  },

  async performLogin() {
    const app = getApp();
    let loginResp = null;

    try {
      const code = await this.wxLoginCode();
      try {
        loginResp = await app.api.wxLogin(code);
      } catch (wxErr) {
        if (app.config.enableDevMockFallback) {
          console.warn("wx-login 不可用，切换至开发 Mock 登录:", wxErr.message);
          loginResp = await app.api.mockLogin("wx-dev-local", "");
        } else {
          throw wxErr;
        }
      }
    } catch (outerErr) {
      if (app.config.enableDevMockFallback) {
        loginResp = await app.api.mockLogin("wx-dev-local", "");
      } else {
        throw outerErr;
      }
    }

    app.storage.setTokens({
      accessToken: loginResp.accessToken,
      refreshToken: loginResp.refreshToken
    });
    if (loginResp.user) {
      app.storage.setUserProfile(loginResp.user);
      app.globalData.userProfile = loginResp.user;
    }

    const savedTierId = app.storage.getCurrentTierId();
    const userTierId = loginResp.user && loginResp.user.currentTierId ? loginResp.user.currentTierId : 1;
    const effectiveTierId = savedTierId || userTierId;

    this.applyUserProfile(loginResp.user, effectiveTierId);
    this.setData({
      isLoggedIn: true,
      loginFailed: false,
      serverHealthError: false
    });
    return loginResp;
  },

  applyUserProfile(profile, preferredTierId) {
    if (!profile) return;
    const tierId = preferredTierId || profile.currentTierId || this.data.currentTierId || 1;
    const winRate =
      profile.winRatePercent !== undefined ? `${Number(profile.winRatePercent).toFixed(1)}%` : "0%";
    const seed = profile.userId || profile.username || "self";
    this.setData({
      userInfo: {
        ...this.data.userInfo,
        username: profile.username || "玩家",
        avatarUrl: avatarUtils.resolveAvatarUrl(profile.avatarUrl, seed),
        rating: Math.round(Number(profile.rating || 1500)),
        wins: profile.winGames || 0,
        totalGames: profile.totalGames || 0,
        winRate
      },
      currentTierId: tierId
    });
  },

  async refreshStatsAndProfile() {
    const app = getApp();
    try {
      const [profile, stats] = await Promise.all([app.api.getProfile(), app.api.getStats()]);
      if (profile) {
        app.storage.setUserProfile(profile);
        app.globalData.userProfile = profile;
        this.applyUserProfile(profile, app.storage.getCurrentTierId() || profile.currentTierId);
      }
      if (stats) {
        const starLevel = battleLogic.formatStarLevel(stats.percentile, stats.starLevel);
        const seed = (profile && profile.userId) || stats.userId || stats.username || this.data.userInfo.username;
        this.setData({
          userInfo: {
            ...this.data.userInfo,
            username: stats.username || this.data.userInfo.username,
            avatarUrl: avatarUtils.resolveAvatarUrl(stats.avatarUrl || this.data.userInfo.avatarUrl, seed),
            rating: Math.round(Number(stats.rating || this.data.userInfo.rating)),
            wins: stats.winGames || 0,
            totalGames: stats.totalGames || 0,
            winRate: `${Number(stats.winRatePercent || 0).toFixed(1)}%`,
            rank: stats.rank || 0,
            totalPlayers: stats.totalPlayers || 0,
            percentile: stats.percentile || 0
          },
          currentStar: starLevel
        });
      }
    } catch (err) {
      console.warn("刷新战绩失败:", err);
    }
  },

  async loadCatalog() {
    const app = getApp();
    const overview = await app.api.getCategories();
    const tiers = Array.isArray(overview && overview.tiers) ? overview.tiers : [];
    const rankedPlaylists = Array.isArray(overview && overview.rankedPlaylists)
      ? overview.rankedPlaylists
      : [];

    const tierOptions = tiers.map((t) => t.tierName);
    let tierId = app.storage.getCurrentTierId() || this.data.currentTierId || 1;
    let tierIndex = tiers.findIndex((t) => t.tierId === tierId);
    if (tierIndex < 0 && tiers.length > 0) {
      tierIndex = 0;
      tierId = tiers[0].tierId;
    }

    this.setData({
      tiersData: tiers,
      tierOptions,
      rankedPlaylists,
      currentTierId: tierId,
      currentTierIndex: tierIndex >= 0 ? tierIndex : 0
    });
    this.updatePracticeModesForTier(tierId);
  },

  updatePracticeModesForTier(tierId) {
    const tier = this.data.tiersData.find((t) => t.tierId === tierId) || this.data.tiersData[0];
    if (!tier) {
      this.setData({ practiceModes: [], currentTierName: "未设置" });
      return;
    }
    const practiceModes = (tier.modes || []).map((m) => ({
      modeId: m.modeId,
      title: m.modeName,
      description: m.description,
      difficulty: Math.min(5, Math.max(1, Number(m.difficulty) || 1)),
      questionCount: m.defaultQuestionCount || 5
    }));
    this.setData({
      currentTierId: tier.tierId,
      currentTierName: tier.tierName,
      practiceModes
    });
  },

  async checkPendingActiveBattle() {
    const app = getApp();
    try {
      const active = await app.api.getActiveBattle();
      if (
        active &&
        active.state === "ACTIVE_ROOM" &&
        active.roomSnapshot &&
        String(active.battleId) !== String(app.globalData.lastFinishedBattleId || "")
      ) {
        wx.showModal({
          title: "对局恢复",
          content: "检测到你有一场进行中的实时对战，是否立即重连进入？",
          confirmText: "立即重连",
          cancelText: "稍后",
          success: (res) => {
            if (res.confirm) {
              app.globalData.activeRoomSnapshot = active.roomSnapshot;
              wx.navigateTo({ url: "/pages/battle/battle?mode=ranked" });
            }
          }
        });
      }
    } catch (e) {
      // Non-fatal check
    }
  },

  retryLogin() {
    this.setData({ serverHealthError: false, loginFailed: false });
    this.bootstrapHome();
  },

  async changeTier(e) {
    const idx = Number(e.detail.value);
    const selectedTier = this.data.tiersData[idx];
    if (!selectedTier) return;
    const app = getApp();
    app.storage.setCurrentTierId(selectedTier.tierId);
    this.setData({
      currentTierIndex: idx,
      currentTierId: selectedTier.tierId,
      currentTierName: selectedTier.tierName
    });
    this.updatePracticeModesForTier(selectedTier.tierId);
    try {
      await app.api.updateProfile({ currentTierId: selectedTier.tierId });
    } catch (err) {
      console.warn("同步段位到服务端失败:", err);
    }
  },

  buttonTouchStart(e) {
    const t = e.currentTarget.dataset.button;
    if (t === "start") this.setData({ startButtonActive: true });
    if (t === "practice") this.setData({ practiceButtonActive: true });
  },

  buttonTouchEnd(e) {
    const t = e.currentTarget.dataset.button;
    if (t === "start") this.setData({ startButtonActive: false });
    if (t === "practice") this.setData({ practiceButtonActive: false });
  },

  startRanked(e) {
    soundUtils.play("tap");
    const playlistId = e.currentTarget.dataset.playlistId;
    wx.navigateTo({
      url: `/pages/loading/loading?mode=ranked&playlistId=${playlistId}`
    });
  },

  startPractice(e) {
    soundUtils.play("tap");
    const modeId = e.currentTarget.dataset.modeId;
    const count = e.currentTarget.dataset.count || 5;
    wx.navigateTo({
      url: `/pages/loading/loading?mode=practice&modeId=${modeId}&count=${count}`
    });
  },

  async openLeaderboard() {
    soundUtils.play("tap");
    const app = getApp();
    this.setData({ showLeaderboard: true, leaderboardLoading: true });
    try {
      const resp = await app.api.getLeaderboard(20);
      const entries = Array.isArray(resp && resp.entries)
        ? resp.entries.map((entry) => ({
            ...entry,
            ratingRounded: Math.round(Number(entry.rating || 1500)),
            resolvedAvatar: avatarUtils.resolveAvatarUrl(entry.avatarUrl, entry.userId || entry.username),
            rankBadgeClass: entry.rank <= 3 ? `top-${entry.rank}` : ""
          }))
        : [];
      this.setData({
        leaderboardData: resp ? { ...resp, entries } : null,
        leaderboardLoading: false
      });
    } catch (err) {
      this.setData({ leaderboardLoading: false });
      wx.showToast({ title: err.message || "获取排行榜失败", icon: "none" });
    }
  },

  closeLeaderboard() {
    this.setData({ showLeaderboard: false });
  },

  onPracticeSwiperChange(e) {
    const idx = e && e.detail && typeof e.detail.current === "number" ? e.detail.current : 0;
    this.setData({ practiceSwiperIndex: idx });
  },

  noop() {}
});
