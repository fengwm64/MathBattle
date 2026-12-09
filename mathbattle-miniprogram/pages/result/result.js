// pages/result/result.js
// Fullscreen post-battle & practice settlement summary page.

const avatarUtils = require("../../utils/avatar.js");
const soundUtils = require("../../utils/sound.js");

const SPARKLES = [
  { id: 1, leftPct: 12, topPct: 12, delay: "0s", color: "#fde047" },
  { id: 2, leftPct: 86, topPct: 14, delay: "0.25s", color: "#38bdf8" },
  { id: 3, leftPct: 24, topPct: 24, delay: "0.45s", color: "#34d399" },
  { id: 4, leftPct: 74, topPct: 22, delay: "0.15s", color: "#fb923c" },
  { id: 5, leftPct: 16, topPct: 38, delay: "0.6s", color: "#facc15" },
  { id: 6, leftPct: 84, topPct: 36, delay: "0.35s", color: "#60a5fa" },
  { id: 7, leftPct: 36, topPct: 10, delay: "0.5s", color: "#fef08a" },
  { id: 8, leftPct: 64, topPct: 11, delay: "0.2s", color: "#a7f3d0" }
];

function computeThemeClass(result) {
  if (!result) return "neutral";
  if (result.outcomeType === "win") return "win";
  if (result.outcomeType === "lose") return "lose";
  if (result.outcomeType === "draw") return "draw";
  if (result.outcomeType === "aborted" || result.outcomeType === "no_contest") return "neutral";
  if (result.kind === "practice" || result.kind === "errorbook") return "practice";
  return "neutral";
}

function getHeroMeta(result, themeClass) {
  if (themeClass === "win") {
    return { iconSrc: "/assets/icons/trophy-light.svg", tag: "VICTORY" };
  }
  if (themeClass === "lose") {
    return { iconSrc: "/assets/icons/swords.svg", tag: "DEFEAT" };
  }
  if (themeClass === "draw") {
    return { iconSrc: "/assets/icons/handshake.svg", tag: "DRAW" };
  }
  if (result && (result.kind === "practice" || result.kind === "errorbook")) {
    return { iconSrc: "/assets/icons/target.svg", tag: "COMPLETED" };
  }
  if (result && result.outcomeType === "aborted") {
    return { iconSrc: "/assets/icons/pause.svg", tag: "CANCELLED" };
  }
  return { iconSrc: "/assets/icons/pause.svg", tag: "NO CONTEST" };
}

Page({
  data: {
    themeClass: "neutral",
    heroIconSrc: "/assets/icons/trophy-light.svg",
    prestigeTag: "COMPLETED",
    isPerfectPractice: false,
    selfWon: false,
    oppWon: false,
    myPct: 0,
    oppPct: 0,
    deltaClass: "neutral",
    currentRating: 1500,
    totalWins: 0,
    winRateText: "0.0%",
    sparkles: SPARKLES,
    result: {
      kind: "ranked",
      battleId: "",
      playlistId: 1,
      modeId: 0,
      outcomeType: "neutral",
      title: "对局结束",
      subtitle: "感谢参与本场口算比拼！",
      finishReasonLabel: "对局结束",
      myScore: 0,
      oppScore: 0,
      totalQuestions: 5,
      rated: false,
      myRatingDelta: 0,
      deltaText: "+0.0",
      maxCombo: 0,
      accuracyText: "0.0%",
      wrongCount: 0,
      wrongSummary: "",
      player: { name: "玩家", avatar: "/assets/avatars/avatar-1.png", rating: 1500 },
      opponent: { name: "对手", avatar: "/assets/avatars/avatar-2.png", rating: 1500 }
    }
  },

  onLoad() {
    this._unloaded = false;
    const app = getApp();
    const raw = (app.globalData && app.globalData.lastBattleResult) || null;
    const cachedProfile = app.storage && typeof app.storage.getUserProfile === "function"
      ? app.storage.getUserProfile()
      : null;
    const selfSeed = (cachedProfile && (cachedProfile.userId || cachedProfile.username)) || "self";
    const result = raw
      ? {
          kind: raw.kind || "ranked",
          battleId: raw.battleId || "",
          playlistId: Number(raw.playlistId || 1),
          modeId: Number(raw.modeId || 0),
          outcomeType: raw.outcomeType || "neutral",
          title: raw.title || "对局结束",
          subtitle: raw.subtitle || "",
          finishReasonLabel: raw.finishReasonLabel || "对局结束",
          myScore: Number(raw.myScore || 0),
          oppScore: Number(raw.oppScore || 0),
          totalQuestions: Math.max(1, Number(raw.totalQuestions || 5)),
          rated: Boolean(raw.rated),
          myRatingDelta: Number(raw.myRatingDelta || 0),
          deltaText: raw.deltaText || "+0.0",
          maxCombo: Number(raw.maxCombo || 0),
          accuracyText: raw.accuracyText || "0.0%",
          wrongCount: Number(raw.wrongCount || 0),
          wrongSummary: raw.wrongSummary || "",
          player: {
            name: (raw.player && raw.player.name) || "玩家",
            avatar: avatarUtils.resolveAvatarUrl(raw.player && raw.player.avatar, selfSeed),
            rating: Math.round(Number((raw.player && raw.player.rating) || 1500))
          },
          opponent: {
            name: (raw.opponent && raw.opponent.name) || "对手",
            avatar: avatarUtils.resolveAvatarUrl(
              raw.opponent && raw.opponent.avatar,
              raw.battleId || (raw.opponent && raw.opponent.name) || "opp"
            ),
            rating: Math.round(Number((raw.opponent && raw.opponent.rating) || 1500))
          }
        }
      : this.data.result;

    const themeClass = computeThemeClass(result);
    const heroMeta = getHeroMeta(result, themeClass);
    const isPerfectPractice =
      (result.kind === "practice" || result.kind === "errorbook") && result.wrongCount === 0;
    const myPct = Math.max(0, Math.min(100, Math.round((result.myScore / result.totalQuestions) * 100)));
    const oppPct = Math.max(0, Math.min(100, Math.round((result.oppScore / result.totalQuestions) * 100)));

    let deltaClass = "neutral";
    if (result.rated) {
      if (result.myRatingDelta > 0) deltaClass = "up";
      else if (result.myRatingDelta < 0) deltaClass = "down";
    }

    const initRating = Math.round(
      Number((cachedProfile && cachedProfile.rating) || result.player.rating || 1500)
    );
    const initWins = Number((cachedProfile && cachedProfile.wins) || 0);
    const initWinRate = (cachedProfile && cachedProfile.winRate) || "0.0%";

    this.setData({
      result,
      themeClass,
      heroIconSrc: heroMeta.iconSrc,
      prestigeTag: heroMeta.tag,
      isPerfectPractice,
      selfWon: result.outcomeType === "win",
      oppWon: result.outcomeType === "lose",
      myPct,
      oppPct,
      deltaClass,
      currentRating: initRating,
      totalWins: initWins,
      winRateText: initWinRate
    });

    if (themeClass === "win" || isPerfectPractice) {
      soundUtils.play("win");
      if (typeof wx !== "undefined" && typeof wx.vibrateShort === "function") {
        try {
          wx.vibrateShort({ type: "medium" });
        } catch (e) {
          // Ignore unsupported runtimes
        }
      }
    } else if (themeClass === "lose") {
      soundUtils.play("lose");
    } else if (themeClass === "draw" || themeClass === "practice") {
      soundUtils.play("correct");
    }

    this.refreshAuthoritativeProfile();
  },

  onUnload() {
    this._unloaded = true;
  },

  async refreshAuthoritativeProfile() {
    const app = getApp();
    if (!app.api || typeof app.api.getProfile !== "function") return;
    try {
      const profile = await app.api.getProfile();
      if (this._unloaded || !profile) return;
      if (app.storage && typeof app.storage.setUserProfile === "function") {
        app.storage.setUserProfile(profile);
      }
      const nextRating = Math.round(Number(profile.rating || this.data.currentRating || 1500));
      const nextWins = Number(profile.winGames !== undefined ? profile.winGames : profile.wins || 0);
      const nextWinRate = profile.winRatePercent !== undefined
        ? `${Number(profile.winRatePercent).toFixed(1)}%`
        : (profile.winRate || this.data.winRateText);
      this.setData({
        currentRating: nextRating,
        totalWins: nextWins,
        winRateText: nextWinRate
      });
    } catch (e) {
      // Non-fatal; cached rating remains visible
    }
  },

  playAgain() {
    soundUtils.play("tap");
    const r = this.data.result;
    let url = "/pages/loading/loading?mode=ranked&playlistId=" + (r.playlistId || 1);
    if (r.kind === "errorbook") {
      url = `/pages/loading/loading?mode=errorbook&modeId=${r.modeId || 0}&count=${r.totalQuestions || 5}`;
    } else if (r.kind === "practice") {
      url = `/pages/loading/loading?mode=practice&modeId=${r.modeId || 1}&count=${r.totalQuestions || 5}`;
    }
    wx.redirectTo({ url });
  },

  goErrorbook() {
    soundUtils.play("tap");
    wx.switchTab({ url: "/pages/errorbook/errorbook" });
  },

  goHome() {
    soundUtils.play("tap");
    const app = getApp();
    if (app && app.globalData) {
      app.globalData.userInfoUpdated = true;
    }
    if (typeof wx !== "undefined" && typeof wx.switchTab === "function") {
      wx.switchTab({ url: "/pages/home/home" });
    } else if (typeof wx !== "undefined" && typeof wx.reLaunch === "function") {
      wx.reLaunch({ url: "/pages/home/home" });
    }
  }
});
