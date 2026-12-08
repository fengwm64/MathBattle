// utils/ws-client.js
// Singleton WebSocket client with sessionGen fencing, 10s heartbeat, backoff reconnect,
// and Codex v3.12 advisory MATCH_FOUND reconciliation against GET /api/v1/battle/active.

const config = require("./config.js");
const storage = require("./storage.js");
const api = require("./api.js");
const battleLogic = require("./battle-logic.js");

const tracker = battleLogic.createReconciliationTracker();
const listeners = new Map();

let socketTask = null;
let connectPromise = null;
let activeConnectToken = null;
let authenticated = false;
let manualClose = false;
let kicked = false;
let shouldAutoReconnect = false;
let sessionInfo = null;
let activeBattleId = null;
let currentTicketId = null;
let heartbeatTimer = null;
let reconnectTimer = null;
let reconnectAttempt = 0;
const MAX_RECONNECT_ATTEMPTS = 10;
const suppressedCloseTasks = new WeakSet();

function on(event, handler) {
  if (!listeners.has(event)) {
    listeners.set(event, new Set());
  }
  listeners.get(event).add(handler);
  return () => off(event, handler);
}

function off(event, handler) {
  const set = listeners.get(event);
  if (set) {
    set.delete(handler);
  }
}

function emit(event, payload, envelope) {
  const set = listeners.get(event);
  if (!set) return;
  set.forEach((fn) => {
    try {
      fn(payload, envelope);
    } catch (e) {
      console.error(`WS listener error on ${event}:`, e);
    }
  });
}

function stopHeartbeat() {
  if (heartbeatTimer) {
    clearInterval(heartbeatTimer);
    heartbeatTimer = null;
  }
}

function stopReconnect() {
  if (reconnectTimer) {
    clearTimeout(reconnectTimer);
    reconnectTimer = null;
  }
}

function startHeartbeat() {
  stopHeartbeat();
  heartbeatTimer = setInterval(() => {
    if (!authenticated || !socketTask) return;
    sendEnvelope("HEARTBEAT", null, activeBattleId);
  }, config.heartbeatIntervalMs);
}

function sendEnvelope(type, data, battleId, actionId) {
  if (!socketTask) {
    throw new Error("WebSocket 未连接");
  }
  const msg = {
    type,
    actionId: actionId || battleLogic.generateClientId("act"),
    timestamp: Date.now()
  };
  if (battleId !== undefined && battleId !== null && battleId !== "") {
    msg.battleId = String(battleId);
  }
  if (sessionInfo && sessionInfo.runtimeGen) {
    msg.runtimeGen = String(sessionInfo.runtimeGen);
  }
  if (data !== undefined && data !== null) {
    msg.data = data;
  }
  socketTask.send({
    data: JSON.stringify(msg),
    fail: (err) => console.warn("WS 发送失败:", type, err)
  });
  return msg.actionId;
}

async function reconcileActiveBattle(ticketId, hintedBattleId, attempt = 0) {
  if (hintedBattleId && tracker.shouldSuppressMatchFound(hintedBattleId)) {
    return null;
  }
  const effectiveTicket = ticketId || currentTicketId || undefined;
  const resp = await api.getActiveBattle(effectiveTicket);
  const verdict = tracker.reconcileActiveResponse(resp);

  if (verdict.action === "OPEN_ROOM") {
    activeBattleId = String(resp.battleId);
    emit("ROOM_READY_TO_OPEN", resp, resp);
    return resp;
  }
  if (verdict.action === "SHOW_GAME_OVER") {
    activeBattleId = null;
    currentTicketId = null;
    emit("GAME_OVER", resp.outcome, resp);
    return resp;
  }
  if (verdict.action === "RETRY" && attempt < 5) {
    await new Promise((r) => setTimeout(r, verdict.retryAfterMs));
    return reconcileActiveBattle(effectiveTicket, hintedBattleId, attempt + 1);
  }
  emit("RECONCILE_RESULT", verdict, resp);
  return resp;
}

function handleIncomingMessage(raw) {
  let msg;
  try {
    msg = JSON.parse(raw);
  } catch (e) {
    console.warn("无法解析 WS 消息:", raw);
    return;
  }

  const type = msg.type;
  const data = msg.data;

  if (type === "AUTH_OK") {
    authenticated = true;
    shouldAutoReconnect = true;
    reconnectAttempt = 0;
    stopReconnect();
    sessionInfo = {
      userId: String(data.userId),
      sessionGen: data.sessionGen,
      capabilityRev: data.capabilityRev,
      runtimeGen: String(data.runtimeGen)
    };
    startHeartbeat();
    emit("AUTH_OK", data, msg);
    if (activeBattleId || currentTicketId) {
      try {
        sendEnvelope("SYNC_REQ", { ticketId: currentTicketId || null });
      } catch (e) {
        // Ignore transient send issue
      }
      reconcileActiveBattle(currentTicketId).catch((e) => console.warn("重连状态核对失败:", e));
    }
    return;
  }

  if (type === "KICKED") {
    kicked = true;
    manualClose = true;
    shouldAutoReconnect = false;
    stopHeartbeat();
    stopReconnect();
    emit("KICKED", data, msg);
    return;
  }

  if (type === "MATCH_FOUND") {
    const bid = data && data.battleId ? String(data.battleId) : (msg.battleId ? String(msg.battleId) : null);
    if (tracker.shouldSuppressMatchFound(bid)) {
      return;
    }
    emit("MATCH_FOUND", data, msg);
    reconcileActiveBattle(currentTicketId, bid).catch((e) =>
      console.warn("MATCH_FOUND 状态核对失败:", e)
    );
    return;
  }

  if (type === "ROOM_STATE_SNAPSHOT") {
    const bid = data && data.battleId ? String(data.battleId) : (msg.battleId ? String(msg.battleId) : null);
    if (tracker.shouldSuppressMatchFound(bid)) {
      return;
    }
    if (bid) {
      activeBattleId = bid;
    }
    emit("ROOM_STATE_SNAPSHOT", data, msg);
    return;
  }

  if (type === "GAME_OVER") {
    const bid = data && data.battleId ? String(data.battleId) : (msg.battleId ? String(msg.battleId) : null);
    tracker.markTerminal(bid);
    activeBattleId = null;
    currentTicketId = null;
    emit("GAME_OVER", data, msg);
    return;
  }

  if (type === "ERROR" && authenticated) {
    const code = data ? Number(data.code) : 0;
    const msgText = data && data.message ? String(data.message) : "";
    const forceReauth =
      code === 401 ||
      (code === 503 &&
        (msgText.includes("INCARNATION") ||
          msgText.includes("META_MISMATCH") ||
          msgText.includes("RUNTIME_GENERATION")));
    if (forceReauth) {
      const oldTask = socketTask;
      authenticated = false;
      socketTask = null;
      stopHeartbeat();
      if (oldTask) {
        suppressedCloseTasks.add(oldTask);
        if (typeof oldTask.close === "function") {
          try {
            oldTask.close({ code: 3001, reason: "reauth_required" });
          } catch (e) {
            // Ignore close errors
          }
        }
      }
      emit("ERROR", data, msg);
      if (!manualClose && !kicked && shouldAutoReconnect) {
        scheduleReconnect();
      }
      return;
    }
  }

  emit(type, data, msg);
}

function scheduleReconnect() {
  if (manualClose || kicked || !shouldAutoReconnect) return;
  if (reconnectTimer) return;
  if (reconnectAttempt >= MAX_RECONNECT_ATTEMPTS) return;
  const { accessToken } = storage.getTokens();
  if (!accessToken) return;
  stopReconnect();
  const delayMs = Math.min(4000, 500 * Math.pow(2, Math.min(reconnectAttempt, 4)));
  reconnectAttempt += 1;
  reconnectTimer = setTimeout(() => {
    reconnectTimer = null;
    connect().catch((err) => console.warn("WS 重连失败:", err));
  }, delayMs);
}

function connect(retriedRefresh = false) {
  if (authenticated && socketTask) {
    return Promise.resolve(sessionInfo);
  }
  if (connectPromise) {
    return connectPromise;
  }

  const { accessToken } = storage.getTokens();
  if (!accessToken) {
    return Promise.reject(new Error("缺少 accessToken，无法建立 WebSocket 连接"));
  }

  manualClose = false;
  kicked = false;

  let finishedSync = false;
  const myToken = {};
  activeConnectToken = myToken;
  const p = new Promise((resolve, reject) => {
    let settled = false;
    let ignoreClose = false;
    let taskEnded = false;
    let authTimeout = null;
    let task = null;

    const clearConnectState = () => {
      if (activeConnectToken === myToken) {
        connectPromise = null;
        activeConnectToken = null;
      }
    };

    const cleanupAuthListeners = () => {
      off("AUTH_OK", onAuthOk);
      off("ERROR", onAuthErr);
      if (authTimeout) {
        clearTimeout(authTimeout);
        authTimeout = null;
      }
    };

    const failTask = (errMessage, closeReason) => {
      if (taskEnded || ignoreClose) return;
      taskEnded = true;
      finishedSync = true;
      cleanupAuthListeners();
      authenticated = false;
      stopHeartbeat();
      if (socketTask === task) {
        socketTask = null;
      }
      clearConnectState();
      if (task && typeof task.close === "function") {
        try {
          task.close({ code: 3001, reason: closeReason || "ws_failed" });
        } catch (e) {
          // Ignore close errors
        }
      }
      if (!settled) {
        settled = true;
        reject(new Error(errMessage || "WebSocket 连接失败"));
      }
      if (!manualClose && !kicked && shouldAutoReconnect) {
        scheduleReconnect();
      }
    };

    const onAuthOk = (data) => {
      cleanupAuthListeners();
      if (!settled) {
        settled = true;
        finishedSync = true;
        clearConnectState();
        resolve(data);
      }
    };

    const onAuthErr = (errData) => {
      if (!authenticated) {
        if (errData && Number(errData.code) === 401 && !retriedRefresh) {
          ignoreClose = true;
          taskEnded = true;
          finishedSync = true;
          cleanupAuthListeners();
          clearConnectState();
          if (!settled) {
            settled = true;
          }
          if (task) {
            suppressedCloseTasks.add(task);
            if (typeof task.close === "function") {
              try {
                task.close({ code: 1000, reason: "refresh_token" });
              } catch (e) {
                // Ignore close error
              }
            }
          }
          if (socketTask === task) {
            socketTask = null;
          }
          api.refreshAccessToken().then(
            () => {
              connect(true).then(resolve, reject);
            },
            (refreshErr) => {
              shouldAutoReconnect = false;
              stopReconnect();
              reject(refreshErr);
            }
          );
          return;
        }
        if (errData && Number(errData.code) === 401 && retriedRefresh) {
          shouldAutoReconnect = false;
          stopReconnect();
        }
        failTask((errData && errData.message) || "WebSocket 鉴权失败", "auth_failed");
      }
    };

    on("AUTH_OK", onAuthOk);
    on("ERROR", onAuthErr);

    authTimeout = setTimeout(() => {
      failTask("WebSocket 鉴权超时", "auth_timeout");
    }, 8000);

    try {
      task = wx.connectSocket({
        url: config.wsUrl,
        fail: (err) => {
          failTask((err && err.errMsg) || "WebSocket 连接失败", "connect_fail");
        }
      });
    } catch (syncErr) {
      failTask((syncErr && syncErr.message) || "WebSocket 创建失败", "connect_throw");
      return;
    }

    if (!task) {
      failTask("WebSocket 创建返回空句柄", "connect_null");
      return;
    }
    if (taskEnded) {
      if (typeof task.close === "function") {
        try {
          task.close({ code: 3001, reason: "connect_fail" });
        } catch (e) {
          // Ignore close errors
        }
      }
      return;
    }
    socketTask = task;

    task.onOpen(() => {
      if (taskEnded) return;
      try {
        const latestToken = storage.getTokens().accessToken || accessToken;
        sendEnvelope("AUTH", {
          token: latestToken,
          capabilities: config.capabilities
        });
      } catch (e) {
        onAuthErr({ message: e.message });
      }
    });

    task.onMessage((res) => {
      if (typeof res.data === "string") {
        handleIncomingMessage(res.data);
      }
    });

    task.onClose((res) => {
      if (ignoreClose || suppressedCloseTasks.has(task) || (socketTask && socketTask !== task)) {
        return;
      }
      emit("WS_CLOSED", res);
      failTask("WebSocket 连接已关闭", "closed");
    });

    task.onError((err) => {
      if (suppressedCloseTasks.has(task) || (socketTask && socketTask !== task)) {
        return;
      }
      emit("WS_ERROR", err);
      failTask((err && err.errMsg) || "WebSocket 连接错误", "ws_error");
    });
  });

  if (activeConnectToken === myToken && !finishedSync) {
    connectPromise = p;
  }
  return p;
}

function disconnect() {
  manualClose = true;
  shouldAutoReconnect = false;
  stopHeartbeat();
  stopReconnect();
  authenticated = false;
  connectPromise = null;
  activeConnectToken = null;
  activeBattleId = null;
  currentTicketId = null;
  if (socketTask) {
    try {
      socketTask.close({ code: 1000, reason: "client_disconnect" });
    } catch (e) {
      // Ignore close errors
    }
    socketTask = null;
  }
}

async function joinMatch(playlistId, ticketId) {
  await connect();
  currentTicketId = ticketId || battleLogic.generateClientId("tkt");
  sendEnvelope("MATCH_JOIN", {
    playlistId: Number(playlistId),
    ticketId: currentTicketId
  });
  return currentTicketId;
}

function cancelMatch(ticketId) {
  const tid = ticketId || currentTicketId;
  currentTicketId = null;
  if (!authenticated || !socketTask) return;
  sendEnvelope("MATCH_CANCEL", { ticketId: tid || null });
}

function sendRoomReady(battleId) {
  return sendEnvelope("ROOM_READY", null, battleId || activeBattleId);
}

function submitAnswer(battleId, questionIndex, answer, actionId) {
  return sendEnvelope(
    "SUBMIT_ANSWER",
    { questionIndex: Number(questionIndex), answer: String(answer) },
    battleId || activeBattleId,
    actionId
  );
}

function sendSurrender(battleId) {
  return sendEnvelope("SURRENDER", null, battleId || activeBattleId);
}

function sendSyncReq(ticketId) {
  return sendEnvelope("SYNC_REQ", { ticketId: ticketId || currentTicketId || null });
}

function markBattleTerminal(battleId) {
  tracker.markTerminal(battleId);
  if (activeBattleId && String(battleId) === String(activeBattleId)) {
    activeBattleId = null;
  }
}

function getSessionInfo() {
  return sessionInfo;
}

module.exports = {
  on,
  off,
  connect,
  disconnect,
  joinMatch,
  cancelMatch,
  sendRoomReady,
  submitAnswer,
  sendSurrender,
  sendSyncReq,
  reconcileActiveBattle,
  markBattleTerminal,
  getSessionInfo
};
