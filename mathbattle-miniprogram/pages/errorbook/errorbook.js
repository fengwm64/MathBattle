// pages/errorbook/errorbook.js
const battleLogic = require("../../utils/battle-logic.js");
const soundUtils = require("../../utils/sound.js");
const { getCapsuleHeaderMetrics } = require("../../utils/layout.js");

Page({
  data: {
    errorList: [],
    totalErrors: 0,
    byMode: [],
    frequentErrors: [],
    currentPage: 1,
    pageSize: 10,
    totalPages: 1,
    currentModeId: 0,
    isLoading: false,
    showDeleteModal: false,
    fingerprintToDelete: "",
    isLoadingMore: false,
    hasReachedEnd: false,
    headerTopPx: 48,
    headerHeightPx: 32,
    headerRightReservePx: 108
  },

  onLoad() {
    this._skipNextShow = true;
    this.setData(getCapsuleHeaderMetrics());
    this.refreshAll();
  },

  onShow() {
    if (typeof wx !== "undefined" && typeof wx.showTabBar === "function") {
      wx.showTabBar({ animation: false, fail() {} });
    }
    if (this._skipNextShow) {
      this._skipNextShow = false;
      return;
    }
    this.refreshAll();
  },

  onReachBottom() {
    this.loadMoreErrors();
  },

  async refreshAll() {
    const app = getApp();
    const { accessToken } = app.storage.getTokens();
    if (!accessToken) {
      wx.showToast({ title: "请先登录", icon: "none" });
      return;
    }
    this.setData({ isLoading: true, currentPage: 1 });
    try {
      await Promise.all([this.loadErrorStats(), this.loadErrorList(1, false)]);
    } finally {
      this.setData({ isLoading: false });
    }
  },

  async loadErrorStats() {
    const app = getApp();
    try {
      const data = await app.api.getErrorbookStats();
      const topFrequent = Array.isArray(data && data.topFrequent) ? data.topFrequent : [];
      const maxCount = topFrequent.length > 0 ? Math.max(...topFrequent.map((i) => i.errorCount || 1)) : 1;

      const processedFrequent = topFrequent.map((item) => {
        const parsed = battleLogic.parsePromptWithBlank(item.questionContent);
        const displayPrompt = parsed.hasBlank
          ? `${parsed.before}____${parsed.after}`
          : item.questionContent;
        const weight = maxCount > 0 ? (item.errorCount || 0) / maxCount : 0;
        return {
          ...item,
          parsedContent: displayPrompt,
          weightPercentage: `${Math.round(weight * 100)}%`
        };
      });

      this.setData({
        totalErrors: (data && data.totalErrors) || 0,
        byMode: Array.isArray(data && data.byMode) ? data.byMode : [],
        frequentErrors: processedFrequent
      });
    } catch (err) {
      console.error("[错题本] 获取统计失败:", err);
      wx.showToast({ title: err.message || "获取错题统计失败", icon: "none" });
    }
  },

  async loadErrorList(page = 1, append = false) {
    const app = getApp();
    const { pageSize, currentModeId } = this.data;
    const reqSeq = (this._listReqSeq || 0) + 1;
    this._listReqSeq = reqSeq;
    try {
      const raw = await app.api.getErrorbookList(currentModeId, page, pageSize);
      if (reqSeq !== this._listReqSeq) {
        return;
      }
      const paged = battleLogic.normalizePagination(raw);

      const processed = paged.items.map((item) => {
        const parsed = battleLogic.parsePromptWithBlank(item.questionContent);
        return {
          ...item,
          parsedContent: parsed.hasBlank
            ? `${parsed.before}____${parsed.after}`
            : item.questionContent,
          occurredDisplay: item.lastOccurredAt ? String(item.lastOccurredAt).replace("T", " ").slice(0, 16) : ""
        };
      });

      const mergedList = append ? [...this.data.errorList, ...processed] : processed;
      this.setData({
        errorList: mergedList,
        currentPage: paged.page,
        totalPages: paged.totalPages,
        hasReachedEnd: paged.page >= paged.totalPages
      });
    } catch (err) {
      console.error("[错题本] 获取列表失败:", err);
      wx.showToast({ title: err.message || "获取错题列表失败", icon: "none" });
    }
  },

  async loadMoreErrors() {
    if (this.data.isLoading || this.data.isLoadingMore || this.data.currentPage >= this.data.totalPages) {
      return;
    }
    this.setData({ isLoadingMore: true });
    try {
      await this.loadErrorList(this.data.currentPage + 1, true);
    } finally {
      this.setData({ isLoadingMore: false });
    }
  },

  switchMode(e) {
    soundUtils.play("tap");
    const modeId = Number(e.currentTarget.dataset.modeId || 0);
    if (modeId === this.data.currentModeId) return;
    this.setData({
      currentModeId: modeId,
      currentPage: 1,
      errorList: []
    });
    this.loadErrorList(1, false);
  },

  generatePractice() {
    soundUtils.play("tap");
    const modeId = this.data.currentModeId > 0 ? this.data.currentModeId : "";
    wx.navigateTo({
      url: `/pages/loading/loading?mode=errorbook&modeId=${modeId}&count=5`
    });
  },

  showDeleteConfirm(e) {
    const fingerprint = e.currentTarget.dataset.fingerprint;
    if (!fingerprint) return;
    this.setData({
      showDeleteModal: true,
      fingerprintToDelete: fingerprint
    });
  },

  cancelDelete() {
    this.setData({
      showDeleteModal: false,
      fingerprintToDelete: ""
    });
  },

  async confirmDelete() {
    const app = getApp();
    const fp = this.data.fingerprintToDelete;
    this.setData({ showDeleteModal: false, fingerprintToDelete: "" });
    if (!fp) return;

    try {
      await app.api.markErrorMastered(fp);
      soundUtils.play("correct");
      wx.showToast({ title: "已标记掌握", icon: "success" });
      await this.refreshAll();
    } catch (err) {
      wx.showToast({ title: err.message || "操作失败", icon: "none" });
    }
  },

  onShareAppMessage() {
    return {
      title: "数学战场-错题本",
      path: "/pages/home/home"
    };
  }
});
