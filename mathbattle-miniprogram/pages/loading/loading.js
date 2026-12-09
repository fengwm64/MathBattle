// pages/loading/loading.js
const battleLogic = require("../../utils/battle-logic.js");
const avatarUtils = require("../../utils/avatar.js");

Page({
  data: {
    mode: "ranked", // ranked | practice | errorbook
    playlistId: 1,
    modeId: 1,
    count: 5,
    ticketId: "",
    statusText: "正在准备模型与连接...",
    loadingProgress: 0,
    elapsedSec: 0,
    showProgress: true,
    canRetry: false,
    canCancelMatch: false,
    downloadSuccess: false,
    showDoorAnimation: false,
    animationFinished: false,

    player: {
      avatar: "/assets/avatars/avatar-1.png",
      name: "玩家"
    },
    opponent: {
      avatar: "/assets/avatars/avatar-2.png",
      name: "寻找实时对手..."
    }
  },

  onLoad(options) {
    this._timers = [];
    this._unsubs = [];
    this._isCancelled = false;
    this._navigatingToBattle = false;

    const app = getApp();
    const cachedProfile = app.storage.getUserProfile();
    if (cachedProfile) {
      const seed = cachedProfile.userId || cachedProfile.username || "self";
      this.setData({
        "player.name": cachedProfile.username || "玩家",
        "player.avatar": avatarUtils.resolveAvatarUrl(cachedProfile.avatarUrl, seed)
      });
    }

    const mode = options.mode || "ranked";
    const playlistId = Number(options.playlistId || 1);
    const modeId = mode === "errorbook" ? Number(options.modeId || 0) : Number(options.modeId || 1);
    const count = Number(options.count || 5);

    this.setData({ mode, playlistId, modeId, count });
    this.startFlow();
  },

  onUnload() {
    this._isCancelled = true;
    this.cleanupResources();
    const app = getApp();
    if (this.data.mode === "ranked" && !this._navigatingToBattle && this.data.ticketId) {
      app.wsClient.cancelMatch(this.data.ticketId);
    }
  },

  addTimer(handle, isInterval = false) {
    this._timers.push({ handle, isInterval });
    return handle;
  },

  cleanupResources() {
    (this._timers || []).forEach((t) => {
      if (t.isInterval) clearInterval(t.handle);
      else clearTimeout(t.handle);
    });
    this._timers = [];
    (this._unsubs || []).forEach((unsub) => {
      try {
        unsub();
      } catch (e) {
        // Ignore
      }
    });
    this._unsubs = [];
  },

  async startFlow() {
    this._isCancelled = false;
    this.setData({ canRetry: false, loadingProgress: 5 });

    try {
      const app = getApp();
      try {
        await app.modelManager.ensureModelReady((pct) => {
          this.setData({
            loadingProgress: Math.max(10, Math.round(pct * 0.5)),
            statusText: pct < 100 ? `校验/下载手写模型 ${pct}%` : "手写识别模型就绪"
          });
        });
        app.globalData.modelReadyForSession = true;
        this.setData({ downloadSuccess: true, loadingProgress: 55 });
      } catch (modelErr) {
        console.warn("模型准备失败，降级使用按键作答:", modelErr);
        app.globalData.modelReadyForSession = false;
        if (app.storage && typeof app.storage.clearModelMeta === "function") {
          app.storage.clearModelMeta();
        }
        this.setData({ downloadSuccess: false, loadingProgress: 55 });
        wx.showToast({ title: "手写模型暂不可用，可使用按键作答", icon: "none" });
      }

      if (this._isCancelled) return;

      if (this.data.mode === "practice") {
        await this.startPracticeFlow();
      } else if (this.data.mode === "errorbook") {
        await this.startErrorbookFlow();
      } else {
        await this.startRankedFlow();
      }
    } catch (err) {
      console.error("加载流程失败:", err);
      this.cleanupResources();
      this.setData({
        canRetry: true,
        canCancelMatch: false,
        statusText: err.message || "加载失败，请重试"
      });
      wx.showToast({ title: err.message || "加载失败", icon: "none" });
    }
  },

  async startPracticeFlow() {
    const app = getApp();
    this.setData({ statusText: "正在生成练习题目...", loadingProgress: 75 });
    const bundle = await app.api.startPractice(this.data.modeId, this.data.count);
    app.globalData.practiceBundle = {
      mode: "practice",
      sessionId: bundle.sessionId,
      modeId: bundle.modeId,
      modeName: bundle.modeName,
      questions: bundle.questions || []
    };
    this.playDoorAndEnter(`/pages/battle/battle?mode=practice&modeId=${bundle.modeId}&count=${this.data.count}`);
  },

  async startErrorbookFlow() {
    const app = getApp();
    this.setData({ statusText: "正在生成错题巩固练习...", loadingProgress: 75 });
    const bundle = await app.api.startErrorbookPractice(this.data.modeId, this.data.count);
    app.globalData.practiceBundle = {
      mode: "errorbook",
      sessionId: bundle.sessionId,
      modeId: bundle.modeId,
      studyTip: bundle.studyTip || "",
      focusSkillTags: bundle.focusSkillTags || [],
      questions: bundle.questions || []
    };
    this.playDoorAndEnter(`/pages/battle/battle?mode=errorbook&modeId=${this.data.modeId}&count=${this.data.count}`);
  },

  async startRankedFlow() {
    const app = getApp();
    this.setData({ statusText: "连接实时对战网关...", loadingProgress: 65 });

    const ticketId = battleLogic.generateClientId("tkt");
    this._reauthRetried = false;
    this.setData({ ticketId, canCancelMatch: true });

    const onRoomReady = (resp) => {
      if (this._isCancelled || this._navigatingToBattle) return;
      const snap = resp && resp.roomSnapshot ? resp.roomSnapshot : null;
      if (!snap) return;

      this.cleanupResources();
      app.globalData.activeRoomSnapshot = snap;
      const oppName = snap.opponent && snap.opponent.username ? snap.opponent.username : "匹配成功";
      const oppAvatar = avatarUtils.resolveAvatarUrl(
        snap.opponent && snap.opponent.avatarUrl,
        (snap.opponent && snap.opponent.userId) || snap.battleId || oppName
      );

      this.setData({
        loadingProgress: 100,
        "opponent.name": oppName,
        "opponent.avatar": oppAvatar,
        canCancelMatch: false,
        showDoorAnimation: false,
        statusText: "对手已就位，进入赛场！"
      });
      this._navigatingToBattle = true;
      const targetUrl = `/pages/battle/battle?mode=ranked&ticketId=${encodeURIComponent(ticketId)}&playlistId=${this.data.playlistId}`;
      const enterTimer = setTimeout(() => {
        wx.redirectTo({ url: targetUrl });
      }, 220);
      this.addTimer(enterTimer, false);
    };

    const onGameOver = (outcome) => {
      if (this._isCancelled || this._navigatingToBattle) return;
      this._isCancelled = true;
      this.cleanupResources();
      this.setData({ canCancelMatch: false });
      const msg =
        outcome && outcome.status === "ABORTED"
          ? "对局准备超时或已取消"
          : "该对局已结束";
      wx.showModal({
        title: "匹配结束",
        content: msg,
        showCancel: false,
        success: () => wx.navigateBack({ delta: 1 })
      });
    };

    const onWsError = (err) => {
      if (this._isCancelled || this._navigatingToBattle) return;
      console.warn("匹配过程收到网关错误:", err);
      const code = err ? Number(err.code) : 0;
      if (code === 503 || code === 401) {
        if (!this._reauthRetried) {
          this._reauthRetried = true;
          this.setData({ statusText: "连接恢复中，正在重新加入匹配..." });
          const retryTimer = setTimeout(() => {
            if (this._isCancelled || this._navigatingToBattle) return;
            app.wsClient.joinMatch(this.data.playlistId, ticketId).catch((rejoinErr) => {
              if (this._isCancelled || this._navigatingToBattle) return;
              this.cleanupResources();
              this.setData({
                canRetry: true,
                canCancelMatch: false,
                statusText: (rejoinErr && rejoinErr.message) || "重新加入匹配失败，请重试"
              });
            });
          }, 300);
          this.addTimer(retryTimer, false);
          return;
        }
        this.cleanupResources();
        this.setData({
          canRetry: true,
          canCancelMatch: false,
          statusText: (err && err.message) || "连接已重置，请重试"
        });
      }
      wx.showToast({ title: (err && err.message) || "匹配异常", icon: "none" });
    };

    this._unsubs.push(app.wsClient.on("ROOM_READY_TO_OPEN", onRoomReady));
    this._unsubs.push(app.wsClient.on("GAME_OVER", onGameOver));
    this._unsubs.push(app.wsClient.on("ERROR", onWsError));

    await app.wsClient.joinMatch(this.data.playlistId, ticketId);
    if (this._isCancelled) {
      app.wsClient.cancelMatch(ticketId);
      return;
    }
    this.setData({
      loadingProgress: 80,
      statusText: "正在匹配实力相近的对手..."
    });

    const elapsedTimer = setInterval(() => {
      const next = this.data.elapsedSec + 1;
      this.setData({
        elapsedSec: next,
        statusText: `正在匹配对手 (${next}s)...`
      });
    }, 1000);
    this.addTimer(elapsedTimer, true);

    const pollTimer = setInterval(() => {
      if (this._isCancelled || this._navigatingToBattle) return;
      app.wsClient.reconcileActiveBattle(ticketId).catch(() => {});
    }, 3000);
    this.addTimer(pollTimer, true);
  },

  playDoorAndEnter(url) {
    if (this._isCancelled || this._navigatingToBattle) return;
    this._navigatingToBattle = true;
    this.cleanupResources();
    this.setData({
      loadingProgress: 100,
      animationFinished: true,
      showProgress: false,
      showDoorAnimation: true
    });
    const t = setTimeout(() => {
      wx.redirectTo({ url });
    }, 600);
    this.addTimer(t, false);
  },

  cancelMatch() {
    this._isCancelled = true;
    this.cleanupResources();
    const app = getApp();
    if (this.data.ticketId) {
      app.wsClient.cancelMatch(this.data.ticketId);
    }
    wx.navigateBack({ delta: 1 });
  },

  retryLoad() {
    this.cleanupResources();
    this.startFlow();
  }
});
