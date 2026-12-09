// utils/layout.js
// Safe capsule header metrics derived from WeChat menu button and window info.

function getCapsuleHeaderMetrics() {
  const defaults = {
    headerTopPx: 48,
    headerHeightPx: 32,
    headerRightReservePx: 108
  };
  try {
    if (typeof wx === "undefined") return defaults;
    const rect = typeof wx.getMenuButtonBoundingClientRect === "function"
      ? wx.getMenuButtonBoundingClientRect()
      : null;
    const windowInfo = typeof wx.getWindowInfo === "function"
      ? wx.getWindowInfo()
      : null;

    const headerTopPx = rect && rect.top > 0 ? Math.round(rect.top) : defaults.headerTopPx;
    const headerHeightPx = rect && rect.height > 0 ? Math.round(rect.height) : defaults.headerHeightPx;
    const winWidth = windowInfo && windowInfo.windowWidth > 0 ? windowInfo.windowWidth : 375;
    const headerRightReservePx = rect && rect.left > 0
      ? Math.max(100, Math.round(winWidth - rect.left + 12))
      : defaults.headerRightReservePx;

    return { headerTopPx, headerHeightPx, headerRightReservePx };
  } catch (e) {
    return defaults;
  }
}

module.exports = {
  getCapsuleHeaderMetrics
};
