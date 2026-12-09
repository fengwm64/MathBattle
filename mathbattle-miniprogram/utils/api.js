// utils/api.js
// Unified REST client with Bearer auth, single-flight 401 refresh, and RustFS direct PUT upload.

const config = require("./config.js");
const storage = require("./storage.js");

let refreshPromise = null;

function buildQuery(params) {
  const parts = [];
  Object.keys(params || {}).forEach((key) => {
    const val = params[key];
    if (val !== undefined && val !== null && val !== "") {
      parts.push(`${encodeURIComponent(key)}=${encodeURIComponent(String(val))}`);
    }
  });
  return parts.length ? `?${parts.join("&")}` : "";
}

function rawRequest(options) {
  return new Promise((resolve, reject) => {
    wx.request({
      url: options.url,
      method: options.method || "GET",
      header: options.header || {},
      data: options.data,
      success: (res) => resolve(res),
      fail: (err) => reject(err)
    });
  });
}

async function performRefresh() {
  if (refreshPromise) {
    return refreshPromise;
  }
  const { refreshToken } = storage.getTokens();
  if (!refreshToken) {
    storage.clearAuth();
    throw new Error("未登录或登录已过期");
  }
  refreshPromise = rawRequest({
    url: `${config.apiBaseUrl}/api/v1/auth/refresh`,
    method: "POST",
    header: { "Content-Type": "application/json" },
    data: { refreshToken }
  })
    .then((res) => {
      if (res.statusCode === 200 && res.data && res.data.code === 0 && res.data.data) {
        const d = res.data.data;
        storage.setTokens({
          accessToken: d.accessToken,
          refreshToken: d.refreshToken
        });
        return d.accessToken;
      }
      storage.clearAuth();
      throw new Error((res.data && res.data.message) || "Token 刷新失败");
    })
    .finally(() => {
      refreshPromise = null;
    });
  return refreshPromise;
}

async function request(path, options = {}) {
  const { method = "GET", data, auth = true, retryOn401 = true } = options;
  const header = { ...(options.header || {}) };
  if (method !== "GET" && !header["Content-Type"]) {
    header["Content-Type"] = "application/json";
  }
  const sentAccessToken = auth ? storage.getTokens().accessToken || "" : "";
  if (auth && sentAccessToken) {
    header.Authorization = `Bearer ${sentAccessToken}`;
  }

  const res = await rawRequest({
    url: `${config.apiBaseUrl}${path}`,
    method,
    header,
    data
  });

  if (res.statusCode === 401 && auth && retryOn401) {
    const latestToken = storage.getTokens().accessToken || "";
    if (!latestToken || latestToken === sentAccessToken) {
      await performRefresh();
    }
    return request(path, { ...options, retryOn401: false });
  }

  if (res.statusCode >= 200 && res.statusCode < 300 && res.data && res.data.code === 0) {
    return res.data.data;
  }

  const errMsg = (res.data && res.data.message) || `请求失败 (${res.statusCode})`;
  const error = new Error(errMsg);
  error.statusCode = res.statusCode;
  error.code = res.data ? res.data.code : res.statusCode;
  throw error;
}

async function checkHealth() {
  const res = await rawRequest({
    url: `${config.apiBaseUrl}/actuator/health`,
    method: "GET"
  });
  return res.statusCode === 200 && res.data && res.data.status === "UP";
}

function wxLogin(code) {
  return request("/api/v1/auth/wx-login", {
    method: "POST",
    data: { code },
    auth: false
  });
}

function mockLogin(mockUserKey, username) {
  return request("/api/v1/auth/mock-login", {
    method: "POST",
    data: { mockUserKey, username },
    auth: false
  });
}

function logout(refreshToken) {
  return request("/api/v1/auth/logout", {
    method: "POST",
    data: { refreshToken },
    auth: false
  });
}

function getProfile() {
  return request("/api/v1/user/profile");
}

function updateProfile(payload) {
  return request("/api/v1/user/profile", {
    method: "PUT",
    data: payload
  });
}

function getStats() {
  return request("/api/v1/user/stats");
}

function presignAvatar(contentType, contentLengthBytes) {
  return request("/api/v1/user/avatar/presign", {
    method: "POST",
    data: { contentType, contentLengthBytes }
  });
}

function readBinaryFile(filePath) {
  return new Promise((resolve, reject) => {
    wx.getFileSystemManager().readFile({
      filePath,
      success: (res) => resolve(res.data),
      fail: (err) => reject(err)
    });
  });
}

async function uploadAvatarDirect(tempFilePath, contentType, fileSize) {
  const mime = contentType || "image/jpeg";
  const presign = await presignAvatar(mime, fileSize);
  const buffer = await readBinaryFile(tempFilePath);
  const putRes = await rawRequest({
    url: presign.uploadUrl,
    method: "PUT",
    header: { "Content-Type": mime },
    data: buffer
  });
  if (putRes.statusCode < 200 || putRes.statusCode >= 300) {
    throw new Error(`头像直传失败 (${putRes.statusCode})`);
  }
  return {
    objectKey: presign.objectKey,
    publicUrl: presign.publicUrl
  };
}

function getHistory(page = 1, pageSize = 10) {
  return request(`/api/v1/user/history${buildQuery({ page, pageSize })}`);
}

function getCategories() {
  return request("/api/v1/game/categories", { auth: false });
}

function startPractice(modeId, count = 5, capabilities = config.capabilities) {
  const capParam = Array.isArray(capabilities) && capabilities.length ? capabilities.join(",") : undefined;
  return request(`/api/v1/game/practice/start${buildQuery({ modeId, count, capabilities: capParam })}`);
}

function judgePracticeAnswer(sessionId, questionIndex, answer) {
  return request("/api/v1/game/practice/answer", {
    method: "POST",
    data: { sessionId, questionIndex, answer }
  });
}

function checkPractice(sessionId, answers) {
  return request("/api/v1/game/practice/check", {
    method: "POST",
    data: { sessionId, answers }
  });
}

function getLeaderboard(limit = 50) {
  return request(`/api/v1/game/leaderboard${buildQuery({ limit })}`);
}

function getActiveBattle(ticketId) {
  return request(`/api/v1/battle/active${buildQuery({ ticketId })}`);
}

function getErrorbookList(modeId, page = 1, pageSize = 10) {
  const params = { page, pageSize };
  if (modeId && Number(modeId) > 0) {
    params.modeId = Number(modeId);
  }
  return request(`/api/v1/errorbook/list${buildQuery(params)}`);
}

function getErrorbookStats() {
  return request("/api/v1/errorbook/stats");
}

function startErrorbookPractice(modeId, count = 5) {
  const params = { count };
  if (modeId && Number(modeId) > 0) {
    params.modeId = Number(modeId);
  }
  return request(`/api/v1/errorbook/practice${buildQuery(params)}`);
}

function markErrorMastered(fingerprint) {
  return request(`/api/v1/errorbook/${encodeURIComponent(fingerprint)}`, {
    method: "DELETE"
  });
}

function getLatestModel() {
  return request("/api/v1/model/latest", { auth: false });
}

module.exports = {
  checkHealth,
  wxLogin,
  mockLogin,
  refreshAccessToken: performRefresh,
  logout,
  getProfile,
  updateProfile,
  getStats,
  presignAvatar,
  uploadAvatarDirect,
  getHistory,
  getCategories,
  startPractice,
  judgePracticeAnswer,
  checkPractice,
  getLeaderboard,
  getActiveBattle,
  getErrorbookList,
  getErrorbookStats,
  startErrorbookPractice,
  markErrorMastered,
  getLatestModel
};
