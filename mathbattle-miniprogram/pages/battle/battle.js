// pages/battle/battle.js
// Unified battle & practice page driven strictly by server snapshots and per-question AnswerSpec.

const inferenceUtils = require("./utils/inference.js");
const handwritingModule = require("./utils/handwriting.js");
const scratchpadModule = require("./utils/scratchpad.js");
const battleLogic = require("../../utils/battle-logic.js");
const avatarUtils = require("../../utils/avatar.js");
const soundUtils = require("../../utils/sound.js");

const staleGuard = battleLogic.createStaleRecognitionGuard();

Page({
  data: {
    mode: "ranked", // ranked | practice | errorbook
    isPractice: false,
    battleId: "",
    sessionId: "",
    selfUserId: "",
    rated: false,
    battleType: "RANKED_PVP",
    roomPhase: "READY", // READY | COUNTDOWN | PLAYING | SETTLING | FINISHED
    phaseCountdownSec: 0,
    remainingMatchSec: 0,
    formattedTime: "00:00",
    studyTip: "",

    totalQuestions: 5,
    currentQuestionIndex: 0,
    currentQuestion: null,
    questionBeforeBank: "",
    questionAfterBank: "",
    inferenceMode: "MULTI_CHAR",
    keypadChars: [],

    showVsOverlay: false,
    vsStageState: "ready", // ready | countdown | opening | closed
    countdownDisplay: "3",
    countdownSubtitle: "锁定题目 · 准备手写",
    countdownPulseEven: false,
    countdownProgressPct: 100,

    userAnswer: "",
    drawn: false,
    handwritingReady: false,
    manualKeypadOpen: false,
    answerStatus: "",
    feedbackBanner: "",
    isShaking: false,
    submitting: false,
    cooldownSec: 0,
    comboCount: 0,

    oppScorePopActive: false,
    oppScorePopText: "+1",
    oppScorePopEven: false,
    oppProgressPulse: false,
    selfScorePopActive: false,
    selfScorePopText: "+1",
    selfScorePopEven: false,
    selfProgressPulse: false,

    player: {
      avatar: "/assets/avatars/avatar-1.png",
      name: "玩家",
      rating: 1500,
      ready: false,
      score: 0,
      connected: true
    },
    opponent: {
      avatar: "/assets/avatars/avatar-2.png",
      name: "对手",
      rating: 1500,
      ready: false,
      score: 0,
      connected: true
    },

    soundEnabled: true,
    showScratchpad: false,
    scratchpadTool: "pen",
    scratchpadBtnStyle: "right:20px;bottom:120px;",
    btnPositionX: 20,
    btnPositionY: 120,
    isMovingBtn: false,
    moveStartX: 0,
    moveStartY: 0,

    isGameFinished: false
  },

  onLoad(options) {
    this._timers = [];
    this._unsubs = [];
    this._timeouts = [];
    this._clockOffsetMs = 0;
    this._countdownDeadlineMs = 0;
    this._matchDeadlineMs = 0;
    this._cooldownUntilMs = 0;
    this._submitTimeout = null;
    this._lastRoomVersion = null;
    this._pendingSubmitActionId = null;
    this._ticketId = options.ticketId || "";
    this._unloaded = false;
    this._settlingPollActive = false;
    this._settlingPollTimer = null;
    this._settlingPollAttempts = 0;
    this._practiceQuestions = [];
    this._practiceIdx = 0;
    this._practiceAnswers = [];
    this._questionShownAtMs = Date.now();
    this._sawCountdown = false;
    this._sawReady = false;
    this._playlistId = Number(options.playlistId || 1);
    this._modeId = Number(options.modeId || 0);
    this._questionCount = Number(options.count || 5);
    this._hasAppliedSnapshot = false;
    this._lastKnownOppScore = 0;
    this._lastKnownSelfScore = 0;
    this._maxCombo = 0;
    this._oppScorePulseTimer = null;
    this._oppScoreHideTimer = null;
    this._selfScorePulseTimer = null;
    this._selfScoreHideTimer = null;

    const app = getApp();
    const mode = options.mode || "ranked";
    const isPractice = mode === "practice" || mode === "errorbook";
    const cachedProfile = app.storage.getUserProfile();
    const selfUserId = cachedProfile && cachedProfile.userId ? String(cachedProfile.userId) : "";

    const initData = {
      mode,
      isPractice,
      selfUserId,
      soundEnabled: soundUtils.isEnabled(),
      "player.name": (cachedProfile && cachedProfile.username) || "玩家",
      "player.avatar": avatarUtils.resolveAvatarUrl(
        cachedProfile && cachedProfile.avatarUrl,
        selfUserId || (cachedProfile && cachedProfile.username) || "self"
      )
    };

    if (!isPractice) {
      initData["player.rating"] = Math.round(Number((cachedProfile && cachedProfile.rating) || 1500));
      const peekSnap = app.globalData && app.globalData.activeRoomSnapshot ? app.globalData.activeRoomSnapshot : null;
      if (peekSnap) {
        if (peekSnap.phase === "PLAYING" || peekSnap.phase === "SETTLING") {
          initData.showVsOverlay = false;
          initData.vsStageState = "closed";
        } else {
          initData.showVsOverlay = true;
          initData.vsStageState = peekSnap.phase === "COUNTDOWN" ? "countdown" : "ready";
          if (peekSnap.phase === "COUNTDOWN") {
            this._sawCountdown = true;
          } else if (peekSnap.phase === "READY") {
            this._sawReady = true;
          }
        }
        if (peekSnap.opponent) {
          initData["opponent.name"] = peekSnap.opponent.username || "对手";
          initData["opponent.avatar"] = avatarUtils.resolveAvatarUrl(
            peekSnap.opponent.avatarUrl,
            peekSnap.opponent.userId || peekSnap.battleId || peekSnap.opponent.username || "opp"
          );
          initData["opponent.rating"] = Math.round(Number(peekSnap.opponent.rating || 1500));
        }
      } else {
        initData.showVsOverlay = true;
        initData.vsStageState = "ready";
      }
    }

    this.setData(initData);

    this.initOptionalAudio();
    this.restoreScratchpadBtnPosition();

    // Initialize MobileNetV3 session ONLY after re-verifying cached file SHA-256 + size + labelMapVersion on disk
    const sessionAllowed = !app.globalData || app.globalData.modelReadyForSession !== false;
    if (sessionAllowed && app.modelManager && typeof app.modelManager.verifyCachedModel === "function") {
      app.modelManager
        .verifyCachedModel()
        .then((verifiedPath) => {
          if (this._unloaded || !verifiedPath) {
            if (!verifiedPath) {
              console.warn("手写模型磁盘校验未通过，仅启用按键作答降级模式");
            }
            return;
          }
          try {
            inferenceUtils.initInference(
              verifiedPath,
              () => {
                console.log("端侧推理会话就绪");
                if (!this._unloaded) {
                  this.setData({ handwritingReady: true });
                  this.registerTimeout(() => this.initHandwritingCanvas(), 60);
                }
              },
              (err) => {
                console.error("推理会话初始化失败:", err);
                if (!this._unloaded) {
                  this._handwritingInited = false;
                  this.setData({ handwritingReady: false });
                  if (typeof handwritingModule.destroy === "function") {
                    handwritingModule.destroy();
                  }
                }
                wx.showToast({ title: "模型加载失败，已切换为键盘作答", icon: "none" });
              }
            );
          } catch (err) {
            console.error("推理会话同步初始化异常:", err);
          }
        })
        .catch((err) => {
          console.warn("校验手写模型异常，降级为按键作答:", err);
        });
    } else {
      console.warn("未检测到已校验的手写模型元数据，仅启用按键作答降级模式");
    }

    this._handwritingInited = false;
    scratchpadModule.init();

    if (isPractice) {
      this.initPracticeMode();
    } else {
      this.initRankedMode(options.ticketId || "");
    }
  },

  initHandwritingCanvas() {
    if (this._unloaded || !this.data.handwritingReady || this._handwritingInited) return;
    if (typeof handwritingModule.init === "function") {
      this._handwritingInited = true;
      handwritingModule.init({
        onDraw: (isDrawing) => this.setData({ drawn: isDrawing }),
        onImageCaptured: (imageData) => this.handleCapturedHandwriting(imageData)
      });
    }
    this.syncHandwritingCanvas();
  },

  onReady() {
    this.syncHandwritingCanvas();
  },

  onUnload() {
    this._unloaded = true;
    this._handwritingInited = false;
    staleGuard.invalidate();
    this.clearAllTimers();
    handwritingModule.destroy();
    scratchpadModule.destroy();
    inferenceUtils.destroyInference();
  },

  initOptionalAudio() {
    this.setData({ soundEnabled: soundUtils.isEnabled() });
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

  playAudio(kind) {
    soundUtils.play(kind);
  },

  restoreScratchpadBtnPosition() {
    const app = getApp();
    const saved = app.storage.getScratchpadBtnPos();
    if (saved) {
      this.setData({
        btnPositionX: saved.x,
        btnPositionY: saved.y,
        scratchpadBtnStyle: `right:${saved.x}px;bottom:${saved.y}px;`
      });
    }
  },

  registerTimeout(fn, delayMs) {
    const id = setTimeout(() => {
      this._timeouts = this._timeouts.filter((t) => t !== id);
      fn();
    }, delayMs);
    this._timeouts.push(id);
    return id;
  },

  clearAllTimers() {
    (this._timers || []).forEach((t) => clearInterval(t));
    this._timers = [];
    (this._timeouts || []).forEach((t) => clearTimeout(t));
    this._timeouts = [];
    if (this._submitTimeout) {
      clearTimeout(this._submitTimeout);
      this._submitTimeout = null;
    }
    this._settlingPollActive = false;
    if (this._settlingPollTimer) {
      clearTimeout(this._settlingPollTimer);
      this._settlingPollTimer = null;
    }
    (this._unsubs || []).forEach((unsub) => {
      try {
        unsub();
      } catch (e) {
        // Ignore
      }
    });
    this._unsubs = [];
    this._holdingCorrectAnim = false;
    this._deferredNextQuestion = null;
    if (this._oppScorePulseTimer) {
      clearTimeout(this._oppScorePulseTimer);
      this._oppScorePulseTimer = null;
    }
    if (this._oppScoreHideTimer) {
      clearTimeout(this._oppScoreHideTimer);
      this._oppScoreHideTimer = null;
    }
    if (this._selfScorePulseTimer) {
      clearTimeout(this._selfScorePulseTimer);
      this._selfScorePulseTimer = null;
    }
    if (this._selfScoreHideTimer) {
      clearTimeout(this._selfScoreHideTimer);
      this._selfScoreHideTimer = null;
    }
  },

  triggerOpponentScorePop(delta = 1) {
    if (this._oppScorePulseTimer) {
      clearTimeout(this._oppScorePulseTimer);
      this._oppScorePulseTimer = null;
    }
    if (this._oppScoreHideTimer) {
      clearTimeout(this._oppScoreHideTimer);
      this._oppScoreHideTimer = null;
    }
    const step = Math.max(1, Number(delta) || 1);
    this.playAudio("oppScore");
    this.setData({
      oppScorePopActive: true,
      oppScorePopText: `+${step}`,
      oppScorePopEven: !this.data.oppScorePopEven,
      oppProgressPulse: true
    });
    this._oppScorePulseTimer = setTimeout(() => {
      this._oppScorePulseTimer = null;
      if (!this._unloaded) {
        this.setData({ oppProgressPulse: false });
      }
    }, 650);
    this._oppScoreHideTimer = setTimeout(() => {
      this._oppScoreHideTimer = null;
      if (!this._unloaded) {
        this.setData({ oppScorePopActive: false });
      }
    }, 950);
  },

  triggerSelfScorePop(delta = 1) {
    if (this._selfScorePulseTimer) {
      clearTimeout(this._selfScorePulseTimer);
      this._selfScorePulseTimer = null;
    }
    if (this._selfScoreHideTimer) {
      clearTimeout(this._selfScoreHideTimer);
      this._selfScoreHideTimer = null;
    }
    const step = Math.max(1, Number(delta) || 1);
    this.setData({
      selfScorePopActive: true,
      selfScorePopText: `+${step}`,
      selfScorePopEven: !this.data.selfScorePopEven,
      selfProgressPulse: true
    });
    this._selfScorePulseTimer = setTimeout(() => {
      this._selfScorePulseTimer = null;
      if (!this._unloaded) {
        this.setData({ selfProgressPulse: false });
      }
    }, 650);
    this._selfScoreHideTimer = setTimeout(() => {
      this._selfScoreHideTimer = null;
      if (!this._unloaded) {
        this.setData({ selfScorePopActive: false });
      }
    }, 950);
  },

  // ---------------- Practice / Errorbook Mode ----------------

  initPracticeMode() {
    const app = getApp();
    const bundle = app.globalData.practiceBundle;
    if (!bundle || !Array.isArray(bundle.questions) || bundle.questions.length === 0) {
      wx.showModal({
        title: "题目未加载",
        content: "请重新选择练习模式进入。",
        showCancel: false,
        success: () => this.navigateHomeTab()
      });
      return;
    }

    this._practiceQuestions = bundle.questions;
    this._practiceIdx = 0;
    this._practiceAnswers = [];
    this._practiceFirstAttempts = new Set();

    this.setData({
      sessionId: bundle.sessionId || "",
      totalQuestions: bundle.questions.length,
      roomPhase: "PLAYING",
      studyTip: bundle.studyTip || ""
    });
    this.syncHandwritingCanvas();

    this.applyActiveQuestion(bundle.sessionId, bundle.questions[0]);
    const tick = setInterval(() => {
      const elapsedSec = Math.max(0, Math.floor((Date.now() - this._questionShownAtMs) / 1000));
      this.setData({ formattedTime: this.formatSeconds(elapsedSec) });
    }, 1000);
    this._timers.push(tick);
  },

  // ---------------- Ranked PvP / AI Bot Mode ----------------

  async initRankedMode(ticketId) {
    const app = getApp();
    const initialSnap = app.globalData.activeRoomSnapshot;
    app.globalData.activeRoomSnapshot = null;

    this._unsubs.push(
      app.wsClient.on("ROOM_STATE_SNAPSHOT", (snap) => this.applyRoomSnapshot(snap)),
      app.wsClient.on("ANSWER_ACK", (ack) => this.handleAnswerAck(ack)),
      app.wsClient.on("ROOM_SETTLING", () => this.onRoomSettling()),
      app.wsClient.on("GAME_OVER", (outcome) => this.handleGameOver(outcome)),
      app.wsClient.on("KICKED", (payload) => {
        if (this.data.isGameFinished) return;
        this.setData({ isGameFinished: true });
        this.clearAllTimers();
        wx.showModal({
          title: "连接已断开",
          content: (payload && payload.reason) || "你的账号在另一设备登录",
          showCancel: false,
          success: () => this.navigateHomeTab()
        });
      }),
      app.wsClient.on("ERROR", (err) => {
        if (this._submitTimeout) {
          clearTimeout(this._submitTimeout);
          this._submitTimeout = null;
        }
        this.setData({ submitting: false });
        if (err && err.message) {
          wx.showToast({ title: err.message, icon: "none" });
        }
      })
    );

    const tick = setInterval(() => this.updateClockDisplay(), 100);
    this._timers.push(tick);

    try {
      await app.wsClient.connect();
      const wsSess = app.wsClient.getSessionInfo();
      if (wsSess && wsSess.userId) {
        this.setData({ selfUserId: String(wsSess.userId) });
      }
      if (initialSnap) {
        try {
          app.wsClient.sendSyncReq(ticketId || undefined);
        } catch (e) {
          // Ignore transient send
        }
        this.applyRoomSnapshot(initialSnap);
      } else {
        const active = await app.api.getActiveBattle(ticketId || undefined);
        if (active && active.state === "ACTIVE_ROOM" && active.roomSnapshot) {
          try {
            app.wsClient.sendSyncReq(ticketId || undefined);
          } catch (e) {
            // Ignore transient send
          }
          this.applyRoomSnapshot(active.roomSnapshot);
        } else if (active && active.state === "CONFIRMED" && active.outcome) {
          this.handleGameOver(active.outcome);
          return;
        } else if (active && active.state === "SETTLING") {
          this.onRoomSettling();
        } else {
          app.wsClient.sendSyncReq(ticketId || undefined);
        }
      }
    } catch (err) {
      wx.showToast({ title: err.message || "连接对战网关失败", icon: "none" });
    }
  },

  onRoomSettling() {
    if (this.data.isGameFinished) return;
    this.setData({
      roomPhase: "SETTLING",
      showVsOverlay: false,
      vsStageState: "closed"
    });
    if (this._settlingPollActive) return;
    this._settlingPollActive = true;
    this._settlingPollAttempts = 0;

    const app = getApp();
    const scheduleNextPoll = () => {
      if (!this._settlingPollActive || this.data.isGameFinished) return;
      const attempt = this._settlingPollAttempts;
      const delayMs = attempt < 10 ? 800 : attempt < 25 ? 2000 : 3000;
      this._settlingPollTimer = setTimeout(async () => {
        this._settlingPollTimer = null;
        if (!this._settlingPollActive || this.data.isGameFinished) return;
        this._settlingPollAttempts += 1;
        if (this._settlingPollAttempts % 5 === 0) {
          try {
            app.wsClient.sendSyncReq(this._ticketId || undefined);
          } catch (e) {
            // Ignore transient WS sync nudge
          }
        }
        try {
          const active = await app.api.getActiveBattle(this._ticketId || undefined);
          if (!this._settlingPollActive || this.data.isGameFinished) return;
          if (active && active.state === "CONFIRMED" && active.outcome) {
            this.handleGameOver(active.outcome);
            return;
          }
        } catch (e) {
          // Ignore transient settle poll error
        }
        scheduleNextPoll();
      }, delayMs);
    };

    scheduleNextPoll();
  },

  compareUnsignedVer(aStr, bStr) {
    const a = String(aStr).trim();
    const b = String(bStr).trim();
    if (a.length !== b.length) return a.length < b.length ? -1 : 1;
    if (a === b) return 0;
    return a < b ? -1 : 1;
  },

  getCountdownSubtitle(sec) {
    if (sec === 3) return "锁定题目 · 准备手写";
    if (sec === 2) return "指尖就位 · 蓄势待发";
    if (sec === 1) return "一触即发！";
    return "准备开战！";
  },

  applyRoomSnapshot(snap) {
    if (!snap || this.data.isGameFinished) return;
    const app = getApp();
    const battleId = String(snap.battleId);
    if (this.data.battleId && this.data.battleId !== battleId) {
      this._lastRoomVersion = null;
    }
    if (snap.roomVersion !== undefined && snap.roomVersion !== null && /^\d+$/.test(String(snap.roomVersion))) {
      const ver = String(snap.roomVersion);
      if (this._lastRoomVersion !== null && this.compareUnsignedVer(ver, this._lastRoomVersion) < 0) {
        return;
      }
      this._lastRoomVersion = ver;
    }
    const serverTimeMs = Number(snap.serverTimeMs || Date.now());
    this._clockOffsetMs = serverTimeMs - Date.now();

    const prevPhase = this.data.roomPhase;
    const self = snap.self || {};
    const opp = snap.opponent || {};
    const nextOppScore = Number(opp.score || 0);
    const nextSelfScore = Number(self.score || 0);
    this._maxCombo = Math.max(this._maxCombo || 0, Number(self.combo || 0));

    this.setData({
      battleId,
      rated: Boolean(snap.rated),
      battleType: snap.battleType || "RANKED_PVP",
      roomPhase: snap.phase,
      totalQuestions: snap.totalQuestions || 5,
      comboCount: self.combo || 0,
      "player.name": self.username || this.data.player.name,
      "player.avatar": avatarUtils.resolveAvatarUrl(
        self.avatarUrl || this.data.player.avatar,
        self.userId || this.data.selfUserId || self.username || "self"
      ),
      "player.rating": Math.round(Number(self.rating !== undefined && self.rating !== null ? self.rating : this.data.player.rating || 1500)),
      "player.ready": Boolean(self.ready),
      "player.score": nextSelfScore,
      "player.connected": self.connected !== false,
      "opponent.name": opp.username || this.data.opponent.name,
      "opponent.avatar": avatarUtils.resolveAvatarUrl(
        opp.avatarUrl || this.data.opponent.avatar,
        opp.userId || battleId || opp.username || "opp"
      ),
      "opponent.rating": Math.round(Number(opp.rating !== undefined && opp.rating !== null ? opp.rating : this.data.opponent.rating || 1500)),
      "opponent.ready": Boolean(opp.ready),
      "opponent.score": nextOppScore,
      "opponent.connected": opp.connected !== false
    });
    if (this._hasAppliedSnapshot && snap.phase === "PLAYING") {
      if (nextOppScore > this._lastKnownOppScore) {
        this.triggerOpponentScorePop(nextOppScore - this._lastKnownOppScore);
      }
      if (nextSelfScore > this._lastKnownSelfScore) {
        this.triggerSelfScorePop(nextSelfScore - this._lastKnownSelfScore);
      }
    }
    this._lastKnownOppScore = nextOppScore;
    this._lastKnownSelfScore = nextSelfScore;
    this._hasAppliedSnapshot = true;

    if (snap.phase !== prevPhase) {
      this.syncHandwritingCanvas();
    }

    if (snap.phase === "READY") {
      this._sawReady = true;
      this.setData({
        showVsOverlay: true,
        vsStageState: "ready",
        countdownProgressPct: 100
      });
      if (!self.ready) {
        try {
          app.wsClient.sendRoomReady(battleId);
        } catch (e) {
          // Ignore transient send
        }
      }
    }

    if (snap.phase === "COUNTDOWN") {
      this._sawCountdown = true;
      this._countdownDeadlineMs = Number(snap.phaseDeadlineMs || 0);
      staleGuard.invalidate();
      const cdUpdate = { currentQuestion: null, userAnswer: "" };
      if (prevPhase !== "COUNTDOWN" || this.data.vsStageState !== "countdown") {
        const remMs = Math.max(0, this._countdownDeadlineMs - serverTimeMs);
        const sec = Math.max(1, Math.min(3, Math.ceil(remMs / 1000)));
        const pct = Math.max(0, Math.min(100, Math.round((remMs / 3000) * 100)));
        cdUpdate.showVsOverlay = true;
        cdUpdate.vsStageState = "countdown";
        cdUpdate.phaseCountdownSec = sec;
        cdUpdate.countdownDisplay = String(sec);
        cdUpdate.countdownSubtitle = this.getCountdownSubtitle(sec);
        cdUpdate.countdownPulseEven = !this.data.countdownPulseEven;
        cdUpdate.countdownProgressPct = pct;
        this.triggerVibrate(sec === 1 ? "heavy" : "light");
        this.playAudio("countdown");
      }
      this.setData(cdUpdate);
    } else if (snap.phase === "PLAYING") {
      if (this.data.showVsOverlay && this.data.vsStageState !== "opening" && this.data.vsStageState !== "closed") {
        if (this._sawCountdown || this._sawReady || prevPhase === "COUNTDOWN") {
          this.setData({
            vsStageState: "opening",
            countdownDisplay: "GO!",
            countdownSubtitle: "全速作答！",
            countdownProgressPct: 0
          });
          this.triggerVibrate("heavy");
          this.playAudio("go");
          this.registerTimeout(() => {
            if (!this._unloaded) {
              this.setData({ showVsOverlay: false, vsStageState: "closed" });
              this.syncHandwritingCanvas();
            }
          }, 500);
        } else {
          this.setData({ showVsOverlay: false, vsStageState: "closed" });
        }
      }

      this._matchDeadlineMs = Number(snap.phaseDeadlineMs || 0);
      this._cooldownUntilMs = Math.max(this._cooldownUntilMs, Number(self.cooldownUntilMs || 0));
      if (snap.currentQuestion) {
        const cur = this.data.currentQuestion;
        if (!cur || cur.questionIndex !== snap.currentQuestion.questionIndex) {
          if (this._holdingCorrectAnim) {
            this._deferredNextQuestion = { battleId, question: snap.currentQuestion };
          } else {
            this.applyActiveQuestion(battleId, snap.currentQuestion);
          }
        }
      }
    } else if (snap.phase === "SETTLING") {
      this._holdingCorrectAnim = false;
      this._deferredNextQuestion = null;
      this.onRoomSettling();
    }
    this.updateClockDisplay();
  },

  updateClockDisplay() {
    const serverNow = Date.now() + this._clockOffsetMs;
    const updates = {};

    if (this.data.roomPhase === "COUNTDOWN" && this._countdownDeadlineMs > 0) {
      const remMs = Math.max(0, this._countdownDeadlineMs - serverNow);
      const sec = remMs <= 0 ? 0 : Math.min(3, Math.ceil(remMs / 1000));
      const pct = Math.max(0, Math.min(100, Math.round((remMs / 3000) * 100)));
      if (sec !== this.data.phaseCountdownSec) {
        updates.phaseCountdownSec = sec;
        if (sec >= 1) {
          updates.countdownDisplay = String(sec);
          updates.countdownSubtitle = this.getCountdownSubtitle(sec);
          updates.countdownPulseEven = !this.data.countdownPulseEven;
          this.triggerVibrate(sec === 1 ? "heavy" : "light");
          this.playAudio("countdown");
        }
      }
      if (Math.abs(pct - this.data.countdownProgressPct) >= 2 || (pct === 0 && this.data.countdownProgressPct !== 0)) {
        updates.countdownProgressPct = pct;
      }
    }
    if (this.data.roomPhase === "PLAYING" && this._matchDeadlineMs > 0) {
      const rem = Math.max(0, Math.ceil((this._matchDeadlineMs - serverNow) / 1000));
      if (rem !== this.data.remainingMatchSec) {
        updates.remainingMatchSec = rem;
        updates.formattedTime = this.formatSeconds(rem);
      }
    }
    const cd = this._cooldownUntilMs > serverNow ? Math.ceil((this._cooldownUntilMs - serverNow) / 1000) : 0;
    if (cd !== this.data.cooldownSec) {
      updates.cooldownSec = cd;
    }

    if (Object.keys(updates).length > 0) {
      this.setData(updates);
    }
  },

  formatSeconds(sec) {
    const s = Math.max(0, Math.floor(sec));
    const m = Math.floor(s / 60);
    const r = s % 60;
    return `${String(m).padStart(2, "0")}:${String(r).padStart(2, "0")}`;
  },

  applyActiveQuestion(battleKey, q) {
    if (!q) return;
    staleGuard.advance(battleKey, q.questionIndex);
    handwritingModule.clearCanvas();

    const prevInferenceMode = this.data.inferenceMode;
    const parsed = battleLogic.parsePromptWithBlank(q.prompt);
    const inferenceMode = battleLogic.decideInferenceMode(q.answerSpec);
    const allowedStr = q.answerSpec && q.answerSpec.allowedChars ? q.answerSpec.allowedChars : "0123456789";
    const keypadChars = Array.from(allowedStr);
    if (typeof handwritingModule.setCaptureTimeout === "function") {
      handwritingModule.setCaptureTimeout(inferenceMode === "SINGLE_CHAR" ? 850 : 1000);
    }

    this._holdingCorrectAnim = false;
    this._deferredNextQuestion = null;
    this._questionShownAtMs = Date.now();
    this.setData({
      currentQuestionIndex: q.questionIndex,
      currentQuestion: q,
      questionBeforeBank: parsed.before,
      questionAfterBank: parsed.after,
      inferenceMode,
      keypadChars,
      userAnswer: "",
      answerStatus: "",
      feedbackBanner: "",
      isShaking: false,
      submitting: false
    });
    if (inferenceMode !== prevInferenceMode) {
      this.syncHandwritingCanvas();
    }
  },

  // ---------------- Handwriting Recognition & Guard ----------------

  handleCapturedHandwriting(imageData) {
    const q = this.data.currentQuestion;
    if (
      !q ||
      this.data.roomPhase !== "PLAYING" ||
      this.data.isGameFinished ||
      this.data.submitting ||
      this.data.answerStatus === "wrong" ||
      this.data.answerStatus === "correct"
    ) {
      return;
    }
    if (this.data.cooldownSec > 0) {
      wx.showToast({ title: `冷却中，请 ${this.data.cooldownSec} 秒后重试`, icon: "none" });
      return;
    }

    const battleKey = this.data.isPractice ? this.data.sessionId : this.data.battleId;
    const token = staleGuard.capture(battleKey, q.questionIndex);

    inferenceUtils.runSpecInference(
      imageData,
      q.answerSpec,
      (recognizedText) => {
        if (!staleGuard.isValid(token) || this.data.isGameFinished) {
          console.log("丢弃切题或结束后的迟到识别结果:", recognizedText);
          return;
        }
        if (!recognizedText) {
          wx.showToast({ title: "未识别出有效字符，请重画或使用下方按键", icon: "none" });
          return;
        }

        if (this.data.inferenceMode === "SINGLE_CHAR") {
          const single = recognizedText.slice(0, 1);
          this.setData({ userAnswer: single });
          this.submitAnswerValue(single);
        } else if (this.data.inferenceMode === "MULTI_CHAR") {
          const maxLen = (q.answerSpec && q.answerSpec.maxLength) || 6;
          const multiAns = recognizedText.slice(0, maxLen);
          this.setData({ userAnswer: multiAns });
          this.submitAnswerValue(multiAns);
        } else {
          const maxLen = (q.answerSpec && q.answerSpec.maxLength) || 6;
          const combined = (this.data.userAnswer + recognizedText).slice(0, maxLen);
          this.setData({ userAnswer: combined });
        }
      },
      (err) => {
        if (!staleGuard.isValid(token)) return;
        wx.showToast({ title: String(err || "手写识别失败"), icon: "none" });
      }
    );
  },

  // Quick keypad / correction controls
  onKeypadChar(e) {
    const ch = e.currentTarget.dataset.ch;
    const q = this.data.currentQuestion;
    if (
      !q ||
      !ch ||
      this.data.roomPhase !== "PLAYING" ||
      this.data.submitting ||
      this.data.answerStatus === "wrong" ||
      this.data.answerStatus === "correct"
    ) {
      return;
    }
    if (this.data.inferenceMode === "SINGLE_CHAR") {
      this.playAudio("tap");
      this.setData({ userAnswer: ch });
      this.submitAnswerValue(ch);
      return;
    }
    this.playAudio("tap");
    const maxLen = (q.answerSpec && q.answerSpec.maxLength) || 8;
    const next = (this.data.userAnswer + ch).slice(0, maxLen);
    this.setData({ userAnswer: next });
  },

  onBackspaceAnswer() {
    const cur = this.data.userAnswer || "";
    if (!cur || this.data.submitting) return;
    this.setData({ userAnswer: cur.slice(0, -1) });
  },

  onClearAnswer() {
    if (this.data.submitting) return;
    handwritingModule.clearCanvas();
    this.setData({ userAnswer: "" });
  },

  toggleManualKeypad() {
    this.setData({ manualKeypadOpen: !this.data.manualKeypadOpen });
    this.syncHandwritingCanvas();
  },

  submitManualAnswer() {
    this.submitAnswerValue(this.data.userAnswer);
  },

  submitAnswerValue(rawAnswer) {
    const ans = String(rawAnswer || "").trim();
    const q = this.data.currentQuestion;
    if (
      !q ||
      !ans ||
      this.data.submitting ||
      this.data.roomPhase !== "PLAYING" ||
      this.data.isGameFinished ||
      this.data.answerStatus === "wrong" ||
      this.data.answerStatus === "correct"
    ) {
      return;
    }
    if (this.data.cooldownSec > 0) {
      wx.showToast({ title: `防枚举冷却中 (${this.data.cooldownSec}s)`, icon: "none" });
      return;
    }

    if (this.data.isPractice) {
      this.handlePracticeSubmit(q, ans);
      return;
    }

    const app = getApp();
    this.setData({ submitting: true });
    if (this._submitTimeout) clearTimeout(this._submitTimeout);
    this._submitTimeout = setTimeout(() => {
      this._submitTimeout = null;
      if (this.data.submitting) {
        this.setData({ submitting: false });
      }
    }, 3000);

    try {
      this._pendingSubmitActionId = app.wsClient.submitAnswer(this.data.battleId, q.questionIndex, ans);
    } catch (err) {
      clearTimeout(this._submitTimeout);
      this._submitTimeout = null;
      this._pendingSubmitActionId = null;
      this.setData({ submitting: false });
      wx.showToast({ title: err.message || "提交失败", icon: "none" });
    }
  },

  triggerVibrate(type) {
    if (typeof wx !== "undefined" && typeof wx.vibrateShort === "function") {
      try {
        wx.vibrateShort({ type });
      } catch (e) {
        // Ignore on unsupported runtimes
      }
    }
  },

  triggerWrongFeedback(resetCombo = false) {
    handwritingModule.clearCanvas();
    this.playAudio("wrong");
    this.triggerVibrate("medium");
    const nextData = {
      answerStatus: "wrong",
      isShaking: true,
      feedbackBanner: "回答错误，请再试一次"
    };
    if (resetCombo) {
      nextData.comboCount = 0;
    }
    this.setData(nextData);

    const wrongQIdx = this.data.currentQuestionIndex;
    this.registerTimeout(() => {
      if (this._unloaded || this.data.isGameFinished || this.data.currentQuestionIndex !== wrongQIdx) return;
      this.setData({
        answerStatus: "",
        isShaking: false,
        userAnswer: "",
        feedbackBanner: ""
      });
    }, 700);
  },

  triggerCorrectFeedback(onAfterAnim) {
    handwritingModule.clearCanvas();
    this.playAudio("correct");
    this.triggerVibrate("light");
    this.setData({
      answerStatus: "correct",
      isShaking: false,
      feedbackBanner: "回答正确！"
    });
    this.registerTimeout(() => {
      if (this._unloaded || this.data.isGameFinished) return;
      if (typeof onAfterAnim === "function") {
        onAfterAnim();
      }
    }, 350);
  },

  handleAnswerAck(ack) {
    if (!ack) return;
    if (this._pendingSubmitActionId && ack.actionId && ack.actionId !== this._pendingSubmitActionId) {
      return;
    }
    if (
      ack.questionIndex !== undefined &&
      this.data.currentQuestionIndex &&
      Number(ack.questionIndex) !== Number(this.data.currentQuestionIndex)
    ) {
      return;
    }
    this._pendingSubmitActionId = null;
    if (this._submitTimeout) {
      clearTimeout(this._submitTimeout);
      this._submitTimeout = null;
    }
    this.setData({ submitting: false });

    const serverNow = Date.now() + this._clockOffsetMs;
    if (ack.cooldownUntilMs && ack.cooldownUntilMs > serverNow) {
      this._cooldownUntilMs = ack.cooldownUntilMs;
      wx.showToast({ title: "连续答错触发 1.5 秒冷却", icon: "none" });
    }

    if (!ack.accepted && !ack.correct) {
      wx.showToast({ title: ack.reason || "提交未受理", icon: "none" });
      return;
    }

    if (ack.correct) {
      this._holdingCorrectAnim = true;
      const nextScore = Number(ack.newScore || 0);
      const nextCombo = Number(ack.newCombo || 0);
      this._maxCombo = Math.max(this._maxCombo || 0, nextCombo);
      if (nextScore > this._lastKnownSelfScore) {
        this.triggerSelfScorePop(nextScore - this._lastKnownSelfScore);
        this._lastKnownSelfScore = nextScore;
      }
      this.setData({
        comboCount: nextCombo,
        "player.score": nextScore
      });
      this.triggerCorrectFeedback(() => {
        this._holdingCorrectAnim = false;
        if (this._deferredNextQuestion && !this.data.isGameFinished && this.data.roomPhase === "PLAYING") {
          const next = this._deferredNextQuestion;
          this._deferredNextQuestion = null;
          this.applyActiveQuestion(next.battleId, next.question);
        }
      });
    } else {
      this.triggerWrongFeedback(true);
    }
  },

  async handlePracticeSubmit(q, ans) {
    if (this.data.submitting || this.data.isGameFinished) return;
    const app = getApp();
    const qIdx = q.questionIndex;

    if (!this._practiceFirstAttempts) {
      this._practiceFirstAttempts = new Set();
    }
    if (!this._practiceFirstAttempts.has(qIdx)) {
      this._practiceFirstAttempts.add(qIdx);
      const elapsedMs = Math.max(0, Date.now() - this._questionShownAtMs);
      this._practiceAnswers.push({
        questionIndex: qIdx,
        answer: ans,
        responseTimeMs: elapsedMs
      });
    }

    this.setData({ submitting: true });
    try {
      const res = await app.api.judgePracticeAnswer(this.data.sessionId, qIdx, ans);
      if (this._unloaded || this.data.isGameFinished) return;
      this.setData({ submitting: false });

      if (!res || !res.correct) {
        this.triggerWrongFeedback(false);
        return;
      }

      this.triggerCorrectFeedback(() => {
        const nextIdx = this._practiceIdx + 1;
        if (nextIdx < this._practiceQuestions.length) {
          this._practiceIdx = nextIdx;
          this.applyActiveQuestion(this.data.sessionId, this._practiceQuestions[nextIdx]);
        } else {
          this.finishPracticeCheck();
        }
      });
    } catch (err) {
      this.setData({ submitting: false });
      wx.showToast({ title: (err && err.message) || "判题失败，请重试", icon: "none" });
    }
  },

  async finishPracticeCheck() {
    const app = getApp();
    this.setData({ isGameFinished: true, submitting: true });
    staleGuard.invalidate();
    wx.showLoading({ title: "服务端批改中..." });

    try {
      const res = await app.api.checkPractice(this.data.sessionId, this._practiceAnswers);
      wx.hideLoading();
      app.globalData.userInfoUpdated = true;

      const wrongItems = (res.details || []).filter((d) => !d.correct);
      const wrongSummary =
        wrongItems.length > 0
          ? `已自动收录 ${wrongItems.length} 道错题`
          : "全部答对，无错题！";
      app.globalData.lastBattleResult = {
        kind: this.data.mode === "errorbook" ? "errorbook" : "practice",
        modeId: this._modeId || 0,
        outcomeType: wrongItems.length === 0 ? "win" : "practice",
        title: wrongItems.length === 0 ? "满分通关！" : "练习完成",
        subtitle: wrongItems.length === 0 ? "全部答对，状态火热！" : "错题已自动收录进错题本，记得巩固哦",
        myScore: res.correctCount,
        totalQuestions: res.totalQuestions,
        accuracyText: `${Number(res.accuracyPercent).toFixed(1)}%`,
        wrongCount: wrongItems.length,
        wrongSummary
      };
      if (typeof wx.redirectTo === "function") {
        wx.redirectTo({ url: "/pages/result/result" });
      } else {
        wx.showModal({
          title: app.globalData.lastBattleResult.title,
          content: `得分: ${res.correctCount}/${res.totalQuestions}\n正确率: ${app.globalData.lastBattleResult.accuracyText}\n${wrongSummary}`,
          showCancel: false,
          success: () => this.navigateHomeTab()
        });
      }
    } catch (err) {
      wx.hideLoading();
      wx.showModal({
        title: "提交失败",
        content: err.message || "网络异常，请重试",
        showCancel: false,
        success: () => this.navigateHomeTab()
      });
    }
  },

  formatFinishReason(reason) {
    switch (String(reason || "")) {
      case "COMPLETED":
        return "全题完赛";
      case "TIMEOUT":
        return "时间到结算";
      case "SURRENDER":
        return "提前认输";
      case "DISCONNECT_TIMEOUT":
        return "掉线结算";
      case "READY_TIMEOUT":
        return "准备超时";
      default:
        return "对局结束";
    }
  },

  handleGameOver(outcome) {
    if (!outcome || this.data.isGameFinished) return;
    const app = getApp();
    this.setData({
      isGameFinished: true,
      roomPhase: "FINISHED",
      showVsOverlay: false,
      vsStageState: "closed"
    });
    staleGuard.invalidate();
    this.clearAllTimers();
    app.wsClient.markBattleTerminal(outcome.battleId);
    app.globalData.lastFinishedBattleId = String(outcome.battleId);
    app.globalData.userInfoUpdated = true;

    const selfId = String(this.data.selfUserId || "");
    const p1Id = String(outcome.p1UserId || "");
    const isP1 = selfId && p1Id === selfId;
    const myScore = isP1 ? outcome.p1Score : outcome.p2Score;
    const oppScore = isP1 ? outcome.p2Score : outcome.p1Score;
    const myDelta = Number(isP1 ? outcome.p1RatingDelta : outcome.p2RatingDelta || 0);

    let outcomeType = "lose";
    let title = "遗憾惜败";
    let subtitle = "差一点点就赢了，再来一局找回手感！";
    if (outcome.status === "ABORTED") {
      outcomeType = "aborted";
      title = "对局已取消";
      subtitle = "本局未能完成开赛，积分未受影响";
    } else if (outcome.status === "NO_CONTEST") {
      outcomeType = "no_contest";
      title = "对局无效";
      subtitle = "对局被判定为无效对局，不计胜负与积分";
    } else if (!outcome.winnerId) {
      outcomeType = "draw";
      title = "握手言和";
      subtitle = "棋逢对手，势均力敌的一战！";
    } else if (String(outcome.winnerId) === selfId) {
      outcomeType = "win";
      title = "恭喜你获胜！";
      subtitle = myScore >= (this.data.totalQuestions || 5) && oppScore < myScore
        ? "火力全开，实力碾压拿下胜利！"
        : "手速与准确率兼备，精彩获胜！";
    }

    const deltaText = outcome.rated
      ? `${myDelta >= 0 ? "+" : ""}${myDelta.toFixed(1)}`
      : "热身局";
    const finishReasonLabel = this.formatFinishReason(outcome.finishReason);

    app.globalData.lastBattleResult = {
      kind: "ranked",
      battleId: String(outcome.battleId || this.data.battleId || ""),
      playlistId: this._playlistId || 1,
      outcomeType,
      title,
      subtitle,
      finishReason: outcome.finishReason || "",
      finishReasonLabel,
      myScore,
      oppScore,
      totalQuestions: this.data.totalQuestions || 5,
      rated: Boolean(outcome.rated),
      myRatingDelta: myDelta,
      deltaText,
      maxCombo: this._maxCombo || 0,
      player: {
        name: this.data.player.name,
        avatar: this.data.player.avatar,
        rating: this.data.player.rating
      },
      opponent: {
        name: this.data.opponent.name,
        avatar: this.data.opponent.avatar,
        rating: this.data.opponent.rating
      }
    };

    if (typeof wx.redirectTo === "function") {
      wx.redirectTo({ url: "/pages/result/result" });
    } else {
      const legacyDelta = outcome.rated
        ? `积分变化: ${myDelta >= 0 ? "+" : ""}${myDelta.toFixed(1)}`
        : "热身排位局（本局不扣分）";
      wx.showModal({
        title,
        content: `终局比分: ${myScore} : ${oppScore}\n结束原因: ${outcome.finishReason}\n${legacyDelta}`,
        showCancel: false,
        success: () => this.navigateHomeTab()
      });
    }
  },

  // ---------------- Exit / Canvas / Scratchpad UI ----------------

  syncHandwritingCanvas() {
    if (!this.data.handwritingReady || typeof handwritingModule.syncSize !== "function") return;
    const run = () => {
      if (!this._unloaded && this.data.handwritingReady) handwritingModule.syncSize();
    };
    if (typeof wx !== "undefined" && typeof wx.nextTick === "function") {
      wx.nextTick(run);
    } else {
      this.registerTimeout(run, 30);
    }
  },

  canvasStart(e) {
    if (typeof handwritingModule.handleStart === "function") {
      handwritingModule.handleStart(e);
    }
  },

  canvasMove(e) {
    handwritingModule.handleMove(e);
  },

  canvasEnd(e) {
    handwritingModule.handleEnd(e);
  },

  canvasClear() {
    handwritingModule.clearCanvas();
  },

  navigateHomeTab() {
    const app = getApp();
    if (app && app.globalData) {
      app.globalData.userInfoUpdated = true;
    }
    if (typeof wx !== "undefined" && typeof wx.switchTab === "function") {
      wx.switchTab({
        url: "/pages/home/home",
        fail: () => {
          if (typeof wx.reLaunch === "function") {
            wx.reLaunch({ url: "/pages/home/home" });
          }
        }
      });
    } else if (typeof wx !== "undefined" && typeof wx.reLaunch === "function") {
      wx.reLaunch({ url: "/pages/home/home" });
    }
  },

  canvasOut() {
    if (this.data.isGameFinished) {
      this.navigateHomeTab();
      return;
    }
    if (!this.data.isPractice && this.data.roomPhase !== "PLAYING") {
      wx.showToast({ title: "对局即将开始，请进入答题后再退出", icon: "none" });
      return;
    }
    const content = this.data.isPractice
      ? "确定退出当前练习吗？进度将不会保存。"
      : "确定提前投降退出对战吗？退出后将按投降结算。";
    wx.showModal({
      title: this.data.isPractice ? "退出练习" : "投降退出",
      content,
      cancelText: "继续",
      confirmText: "确定退出",
      confirmColor: "#FF5252",
      success: (res) => {
        if (!res.confirm) return;
        if (this.data.isPractice) {
          this.setData({ isGameFinished: true });
          this.clearAllTimers();
          this.navigateHomeTab();
          return;
        }
        try {
          getApp().wsClient.sendSurrender(this.data.battleId);
        } catch (e) {
          this.setData({ isGameFinished: true });
          this.clearAllTimers();
          this.navigateHomeTab();
        }
      }
    });
  },

  toggleScratchpad() {
    const next = !this.data.showScratchpad;
    this.setData({ showScratchpad: next });
    if (next) {
      this.registerTimeout(() => scratchpadModule.initCanvas(), 250);
    }
  },

  keepScratchpad() {},

  noopTouch() {},

  selectTool(e) {
    const tool = e.currentTarget.dataset.tool;
    this.setData({ scratchpadTool: tool });
    scratchpadModule.setTool(tool);
  },

  clearScratchpad() {
    scratchpadModule.clearCanvas();
  },

  scratchpadStart(e) {
    scratchpadModule.handleStart(e);
  },

  scratchpadMove(e) {
    scratchpadModule.handleMove(e);
  },

  scratchpadEnd() {
    scratchpadModule.handleEnd();
  },

  startMoveScratchpadBtn(e) {
    if (!e.touches || e.touches.length !== 1) return;
    this.setData({
      moveStartX: e.touches[0].clientX,
      moveStartY: e.touches[0].clientY,
      isMovingBtn: true
    });
  },

  moveScratchpadBtn(e) {
    if (!this.data.isMovingBtn || !e.touches || e.touches.length !== 1) return;
    const windowInfo = wx.getWindowInfo();
    const moveX = e.touches[0].clientX - this.data.moveStartX;
    const moveY = e.touches[0].clientY - this.data.moveStartY;

    let newRight = Math.max(10, Math.min(windowInfo.windowWidth - 100, this.data.btnPositionX - moveX));
    let newBottom = Math.max(10, Math.min(windowInfo.windowHeight - 80, this.data.btnPositionY - moveY));

    this.setData({
      btnPositionX: newRight,
      btnPositionY: newBottom,
      moveStartX: e.touches[0].clientX,
      moveStartY: e.touches[0].clientY,
      scratchpadBtnStyle: `right:${newRight}px;bottom:${newBottom}px;`
    });
  },

  endMoveScratchpadBtn() {
    if (!this.data.isMovingBtn) return;
    getApp().storage.setScratchpadBtnPos(this.data.btnPositionX, this.data.btnPositionY);
    this.setData({ isMovingBtn: false });
  },

  onAvatarError(e) {
    const type = e.currentTarget.dataset.type;
    if (type === "player") {
      this.setData({
        "player.avatar": avatarUtils.resolveAvatarUrl("", this.data.selfUserId || this.data.player.name || "self")
      });
    } else if (type === "opponent") {
      this.setData({
        "opponent.avatar": avatarUtils.resolveAvatarUrl("", this.data.battleId || this.data.opponent.name || "opp")
      });
    }
  }
});
