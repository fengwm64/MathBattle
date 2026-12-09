const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const os = require("node:os");
const path = require("node:path");
const vm = require("node:vm");
const crypto = require("node:crypto");

const LIVE = process.env.RUN_LIVE_E2E === "true";
const ROOT = path.resolve(__dirname, "..");

function createWxClientContext(name) {
  const storageMap = new Map();
  const userDir = fs.mkdtempSync(path.join(os.tmpdir(), `mb-wx-${name}-`));
  const counters = { refreshCalls: 0 };
  const activeSockets = new Set();
  let forceNext401OnUrl = null;

  const fsShim = {
    access({ path: p, success, fail }) {
      if (fs.existsSync(p)) {
        if (success) success({});
      } else if (fail) {
        fail({ errMsg: "no such file" });
      }
    },
    getFileInfo({ filePath, digestAlgorithm, success, fail }) {
      try {
        const buf = fs.readFileSync(filePath);
        const info = { size: buf.length };
        if (digestAlgorithm) {
          info.digest = crypto.createHash(digestAlgorithm.toLowerCase()).update(buf).digest("hex");
        }
        if (success) success(info);
      } catch (e) {
        if (fail) fail({ errMsg: e.message });
      }
    },
    unlink({ filePath, success, fail }) {
      try {
        if (fs.existsSync(filePath)) fs.unlinkSync(filePath);
        if (success) success({});
      } catch (e) {
        if (fail) fail({ errMsg: e.message });
      }
    },
    saveFile({ tempFilePath, filePath, success, fail }) {
      try {
        fs.mkdirSync(path.dirname(filePath), { recursive: true });
        fs.copyFileSync(tempFilePath, filePath);
        if (fs.existsSync(tempFilePath)) fs.unlinkSync(tempFilePath);
        if (success) success({ savedFilePath: filePath });
      } catch (e) {
        if (fail) fail({ errMsg: e.message });
      }
    },
    readFile({ filePath, success, fail }) {
      try {
        const buf = fs.readFileSync(filePath);
        if (success) success({ data: buf });
      } catch (e) {
        if (fail) fail({ errMsg: e.message });
      }
    }
  };

  const wx = {
    env: { USER_DATA_PATH: userDir },
    getStorageSync(key) {
      return storageMap.has(key) ? storageMap.get(key) : "";
    },
    setStorageSync(key, val) {
      storageMap.set(key, val);
    },
    removeStorageSync(key) {
      storageMap.delete(key);
    },
    getFileSystemManager() {
      return fsShim;
    },
    showToast() {},
    showLoading() {},
    hideLoading() {},
    showModal() {},
    request({ url, method = "GET", header = {}, data, success, fail }) {
      if (url.endsWith("/api/v1/auth/refresh")) {
        counters.refreshCalls += 1;
      }
      if (forceNext401OnUrl && forceNext401OnUrl(url, header)) {
        if (success) {
          success({ statusCode: 401, data: { code: 401, message: "simulated expired token" } });
        }
        return;
      }
      const headers = { ...header };
      let body = undefined;
      if (method !== "GET" && method !== "HEAD" && data !== undefined) {
        if (Buffer.isBuffer(data) || data instanceof Uint8Array || data instanceof ArrayBuffer) {
          body = data;
        } else if (typeof data === "string") {
          body = data;
        } else {
          body = JSON.stringify(data);
        }
      }
      fetch(url, { method, headers, body })
        .then(async (resp) => {
          const text = await resp.text();
          let parsed = text;
          const ct = resp.headers.get("content-type") || "";
          if (ct.includes("application/json")) {
            try {
              parsed = JSON.parse(text);
            } catch (_) {
              parsed = text;
            }
          }
          if (success) {
            success({ statusCode: resp.status, data: parsed });
          }
        })
        .catch((err) => {
          if (fail) fail({ errMsg: err.message });
        });
    },
    downloadFile({ url, success, fail }) {
      let progressCb = null;
      const task = {
        onProgressUpdate(fn) {
          progressCb = fn;
        }
      };
      fetch(url)
        .then(async (resp) => {
          if (!resp.ok) {
            if (success) success({ statusCode: resp.status });
            return;
          }
          const ab = await resp.arrayBuffer();
          const tmpFile = path.join(userDir, `dl-${Date.now()}-${Math.random().toString(36).slice(2, 6)}.bin`);
          fs.writeFileSync(tmpFile, Buffer.from(ab));
          if (progressCb) progressCb({ progress: 100 });
          if (success) success({ statusCode: resp.status, tempFilePath: tmpFile });
        })
        .catch((err) => {
          if (fail) fail({ errMsg: err.message });
        });
      return task;
    },
    connectSocket({ url, fail }) {
      const listeners = { open: [], message: [], close: [], error: [] };
      let ws;
      try {
        ws = new WebSocket(url);
      } catch (err) {
        if (fail) fail({ errMsg: err.message });
        throw err;
      }
      const task = {
        _rawWs: ws,
        onOpen(fn) { listeners.open.push(fn); },
        onMessage(fn) { listeners.message.push(fn); },
        onClose(fn) { listeners.close.push(fn); },
        onError(fn) { listeners.error.push(fn); },
        send({ data, success, fail: sendFail }) {
          try {
            ws.send(data);
            if (success) success({});
          } catch (e) {
            if (sendFail) sendFail({ errMsg: e.message });
          }
        },
        close({ code = 1000, reason = "bye" } = {}) {
          try {
            ws.close(code, reason);
          } catch (_) {
            // Ignore close errors
          }
        }
      };
      activeSockets.add(ws);
      ws.addEventListener("open", () => listeners.open.forEach((fn) => fn()));
      ws.addEventListener("message", (ev) => listeners.message.forEach((fn) => fn({ data: String(ev.data) })));
      ws.addEventListener("close", (ev) => {
        activeSockets.delete(ws);
        listeners.close.forEach((fn) => fn({ code: ev.code, reason: ev.reason }));
      });
      ws.addEventListener("error", (ev) => listeners.error.forEach((fn) => fn(ev)));
      return task;
    }
  };

  const sandbox = {
    wx,
    console,
    setTimeout,
    clearTimeout,
    setInterval,
    clearInterval,
    Buffer,
    URL,
    Date,
    Math,
    Number,
    String,
    Boolean,
    Array,
    Object,
    Map,
    Set,
    JSON,
    Promise,
    Error,
    Uint8Array,
    Float32Array,
    Int32Array
  };
  vm.createContext(sandbox);

  const moduleCache = new Map();
  function loadModule(relPath) {
    const absPath = path.resolve(ROOT, relPath);
    if (moduleCache.has(absPath)) {
      return moduleCache.get(absPath).exports;
    }
    const mod = { exports: {} };
    moduleCache.set(absPath, mod);
    const code = fs.readFileSync(absPath, "utf8");
    const localRequire = (req) => {
      if (req.startsWith(".")) {
        return loadModule(path.relative(ROOT, path.resolve(path.dirname(absPath), req)));
      }
      return require(req);
    };
    const wrapped = `(function(exports, require, module, __filename, __dirname) {\n${code}\n})`;
    const fn = vm.runInContext(wrapped, sandbox, { filename: absPath });
    fn(mod.exports, localRequire, mod, absPath, path.dirname(absPath));
    return mod.exports;
  }

  return {
    config: loadModule("utils/config.js"),
    storage: loadModule("utils/storage.js"),
    api: loadModule("utils/api.js"),
    battleLogic: loadModule("utils/battle-logic.js"),
    wsClient: loadModule("utils/ws-client.js"),
    modelManager: loadModule("utils/model-manager.js"),
    inference: loadModule("pages/battle/utils/inference.js"),
    counters,
    setForce401(fn) {
      forceNext401OnUrl = fn;
    },
    dropActiveSockets() {
      for (const ws of activeSockets) {
        try {
          ws.close(3001, "simulated_drop");
        } catch (_) {
          // Ignore
        }
      }
    },
    cleanup() {
      for (const ws of activeSockets) {
        try {
          ws.close(1000, "teardown");
        } catch (_) {
          // Ignore
        }
      }
      activeSockets.clear();
      try {
        fs.rmSync(userDir, { recursive: true, force: true });
      } catch (_) {
        // Ignore
      }
    }
  };
}

function solvePromptDeterministically(prompt) {
  const s = String(prompt || "").trim();
  // Comparison: "a {BANK} b"
  const cmpMatch = s.match(/^(-?\d+)\s+\{BANK\}\s+(-?\d+)$/);
  if (cmpMatch) {
    const a = Number(cmpMatch[1]);
    const b = Number(cmpMatch[2]);
    return a > b ? ">" : a < b ? "<" : "=";
  }
  // Arithmetic: "a + b = {BANK}" or "a - b = {BANK}"
  const addMatch = s.match(/^(-?\d+)\s*\+\s*(-?\d+)\s*=\s*\{BANK\}$/);
  if (addMatch) {
    return String(Number(addMatch[1]) + Number(addMatch[2]));
  }
  const subMatch = s.match(/^(-?\d+)\s*-\s*(-?\d+)\s*=\s*\{BANK\}$/);
  if (subMatch) {
    return String(Number(subMatch[1]) - Number(subMatch[2]));
  }
  const mulMatch = s.match(/^(-?\d+)\s*[×*]\s*(-?\d+)\s*=\s*\{BANK\}$/);
  if (mulMatch) {
    return String(Number(mulMatch[1]) * Number(mulMatch[2]));
  }
  throw new Error(`Unsupported test prompt in solver: ${s}`);
}

function waitForEvent(wsClient, eventName, predicate = () => true, timeoutMs = 15000) {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => {
      off();
      reject(new Error(`Timed out (${timeoutMs}ms) waiting for WS event ${eventName}`));
    }, timeoutMs);
    const off = wsClient.on(eventName, (payload, env) => {
      if (predicate(payload, env)) {
        clearTimeout(timer);
        off();
        resolve({ payload, env });
      }
    });
  });
}

test("Joint FE<->BE 1: mockLogin + single-flight 401 refresh across 5 concurrent requests", { skip: !LIVE }, async () => {
  const ctx = createWxClientContext("j1");
  try {
    const tag = `e2e_j1_${Date.now()}`;
    const login = await ctx.api.mockLogin(tag, "JointJ1");
    assert.ok(login.accessToken && login.refreshToken);
    ctx.storage.setTokens({ accessToken: "corrupted-expired-jwt", refreshToken: login.refreshToken });

    // Force 401 when old token is seen (even before server check), then verify only 1 refresh happens
    ctx.setForce401((url, header) => !url.endsWith("/refresh") && header.Authorization === "Bearer corrupted-expired-jwt");
    const profiles = await Promise.all([
      ctx.api.getProfile(),
      ctx.api.getProfile(),
      ctx.api.getProfile(),
      ctx.api.getProfile(),
      ctx.api.getProfile()
    ]);
    assert.equal(ctx.counters.refreshCalls, 1, "Single-flight refresh should call /auth/refresh exactly once");
    assert.equal(profiles.length, 5);
    profiles.forEach((p) => assert.equal(p.username, "JointJ1"));
  } finally {
    ctx.cleanup();
  }
});

test("Joint FE<->BE 2: model-manager ONNX download + SHA-256 + mobilenetv3-17cls-v2 check", { skip: !LIVE }, async () => {
  const ctx = createWxClientContext("j2");
  try {
    const first = await ctx.modelManager.ensureModelReady();
    assert.equal(first.cached, false);
    assert.equal(first.meta.sizeBytes, 6251132);
    assert.equal(first.meta.labelMapVersion, "mobilenetv3-17cls-v2");
    assert.match(first.meta.sha256, /^[0-9a-f]{64}$/i);
    assert.equal(fs.statSync(first.modelPath).size, 6251132);

    const second = await ctx.modelManager.ensureModelReady();
    assert.equal(second.cached, true);
    assert.equal(second.modelPath, first.modelPath);
  } finally {
    ctx.cleanup();
  }
});

test("Joint FE<->BE 3: RustFS presigned PUT uploadAvatarDirect + updateProfile resolved URL", { skip: !LIVE }, async () => {
  const ctx = createWxClientContext("j3");
  try {
    const tag = `e2e_j3_${Date.now()}`;
    const login = await ctx.api.mockLogin(tag, "JointJ3");
    ctx.storage.setTokens({ accessToken: login.accessToken, refreshToken: login.refreshToken });

    // 1x1 valid minimal PNG bytes
    const pngBytes = Buffer.from(
      "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==",
      "base64"
    );
    const pngPath = path.join(os.tmpdir(), `mb-av-${Date.now()}.png`);
    fs.writeFileSync(pngPath, pngBytes);
    try {
      const uploaded = await ctx.api.uploadAvatarDirect(pngPath, "image/png", pngBytes.length);
      assert.ok(uploaded.objectKey.startsWith(`avatars/${login.user.userId}/`));
      const updated = await ctx.api.updateProfile({ avatarKey: uploaded.objectKey });
      assert.ok(updated.avatarUrl && updated.avatarUrl.startsWith("http"), "Resolved public avatarUrl expected");
      const avResp = await fetch(updated.avatarUrl);
      assert.equal(avResp.status, 200, "Uploaded avatar presigned GET URL must be readable (HTTP 200)");
    } finally {
      if (fs.existsSync(pngPath)) fs.unlinkSync(pngPath);
    }
  } finally {
    ctx.cleanup();
  }
});

test("Joint FE<->BE 4: Practice zero-leakage + all-modes errorbook (modeId=0) + 1x error increment + 3x mastery", { skip: !LIVE }, async () => {
  const ctx = createWxClientContext("j4");
  try {
    const tag = `e2e_j4_${Date.now()}`;
    const login = await ctx.api.mockLogin(tag, "JointJ4");
    ctx.storage.setTokens({ accessToken: login.accessToken, refreshToken: login.refreshToken });

    // Start mode 1 (10以内比大小) 2 questions; assert zero answer leakage
    const started = await ctx.api.startPractice(1, 2);
    assert.equal(started.questions.length, 2);
    for (const q of started.questions) {
      assert.equal("correctAnswer" in q, false, "Practice DTO must not expose correctAnswer");
    }

    const q1Correct = solvePromptDeterministically(started.questions[0].prompt);
    const q2Correct = solvePromptDeterministically(started.questions[1].prompt);
    const wrongForQ2 = q2Correct === ">" ? "<" : ">";

    // Per-question authoritative judge allows retry on wrong without leaking correctAnswer
    const wrongJudge = await ctx.api.judgePracticeAnswer(started.sessionId, started.questions[1].questionIndex, wrongForQ2);
    assert.equal(wrongJudge.correct, false);
    assert.equal("correctAnswer" in wrongJudge, false, "Per-question judge must not expose correctAnswer");
    const rightJudge = await ctx.api.judgePracticeAnswer(started.sessionId, started.questions[1].questionIndex, q2Correct);
    assert.equal(rightJudge.correct, true);

    const check1 = await ctx.api.checkPractice(started.sessionId, [
      { questionIndex: started.questions[0].questionIndex, answer: q1Correct, responseTimeMs: 400 },
      { questionIndex: started.questions[1].questionIndex, answer: wrongForQ2, responseTimeMs: 500 }
    ]);
    assert.equal(check1.correctCount, 1);

    const list1 = ctx.battleLogic.normalizePagination(await ctx.api.getErrorbookList(0, 1, 10));
    assert.equal(list1.total, 1);
    assert.equal(list1.items[0].errorCount, 1);
    assert.equal(list1.items[0].mastered, false);

    // Review wrong once via all-modes errorbook practice (undefined modeId -> all modes): errorCount should become 2, not 3!
    const ebWrongSess = await ctx.api.startErrorbookPractice(undefined, 5);
    assert.equal(ebWrongSess.questions.length, 1);
    await ctx.api.checkPractice(ebWrongSess.sessionId, [
      { questionIndex: 1, answer: wrongForQ2, responseTimeMs: 500 }
    ]);
    const listAfterWrongReview = ctx.battleLogic.normalizePagination(await ctx.api.getErrorbookList(undefined, 1, 10));
    assert.equal(listAfterWrongReview.items[0].errorCount, 2, "Wrong errorbook review must increment errorCount once, not twice");

    // 3 consecutive correct reviews -> mastered = true
    for (let r = 0; r < 3; r++) {
      const ebSess = await ctx.api.startErrorbookPractice(undefined, 5);
      const ans = solvePromptDeterministically(ebSess.questions[0].prompt);
      const res = await ctx.api.checkPractice(ebSess.sessionId, [
        { questionIndex: 1, answer: ans, responseTimeMs: 450 }
      ]);
      assert.equal(res.correctCount, 1);
    }

    const finalList = ctx.battleLogic.normalizePagination(await ctx.api.getErrorbookList(0, 1, 10));
    assert.equal(finalList.items[0].mastered, true);
  } finally {
    ctx.cleanup();
  }
});

test("Joint FE<->BE 5: 2-player real ws-client.js PvP with queued reconnect (P0-1) + mid-match SYNC_REQ + resolved avatar + GAME_OVER", { skip: !LIVE }, async () => {
  const c1 = createWxClientContext("p1");
  const c2 = createWxClientContext("p2");
  try {
    const runTag = `${Date.now()}`;
    const u1 = await c1.api.mockLogin(`e2e_pvp1_${runTag}`, "JointP1");
    const u2 = await c2.api.mockLogin(`e2e_pvp2_${runTag}`, "JointP2");
    c1.storage.setTokens({ accessToken: u1.accessToken, refreshToken: u1.refreshToken });
    c2.storage.setTokens({ accessToken: u2.accessToken, refreshToken: u2.refreshToken });

    // Upload avatar on P1 so we verify resolved public avatarUrl inside live battle snapshot (P1-13 fix)
    const pngBytes = Buffer.from(
      "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==",
      "base64"
    );
    const pngPath = path.join(os.tmpdir(), `mb-pvp-av-${runTag}.png`);
    fs.writeFileSync(pngPath, pngBytes);
    try {
      const up1 = await c1.api.uploadAvatarDirect(pngPath, "image/png", pngBytes.length);
      await c1.api.updateProfile({ avatarKey: up1.objectKey });
    } finally {
      if (fs.existsSync(pngPath)) fs.unlinkSync(pngPath);
    }

    await c1.wsClient.connect();
    await c2.wsClient.connect();

    // P1 joins playlist 1, then drops WS while still queued (verifies ws_auth_bind.lua sessionGen sync)
    const tkt1 = `e2e-pvp-t1-${runTag}`;
    await c1.wsClient.joinMatch(1, tkt1);
    await new Promise((r) => setTimeout(r, 150));
    const reAuthPromise = waitForEvent(c1.wsClient, "AUTH_OK", () => true, 8000);
    c1.dropActiveSockets();
    await reAuthPromise;

    // P2 joins playlist 1 -> both must match & receive ROOM_READY_TO_OPEN
    const ready1P = waitForEvent(c1.wsClient, "ROOM_READY_TO_OPEN", () => true, 12000);
    const ready2P = waitForEvent(c2.wsClient, "ROOM_READY_TO_OPEN", () => true, 12000);
    const tkt2 = `e2e-pvp-t2-${runTag}`;
    await c2.wsClient.joinMatch(1, tkt2);

    const [r1, r2] = await Promise.all([ready1P, ready2P]);
    const battleId = r1.payload.battleId;
    assert.equal(r2.payload.battleId, battleId);
    assert.ok(r1.payload.roomSnapshot.self.avatarUrl.startsWith("http"), "Battle snapshot self.avatarUrl must be resolved URL");
    assert.ok(r2.payload.roomSnapshot.opponent.avatarUrl.startsWith("http"), "Battle snapshot opponent.avatarUrl must be resolved URL");

    // Both mark READY -> wait for PLAYING
    const p1PlayingP = waitForEvent(c1.wsClient, "ROOM_STATE_SNAPSHOT", (s) => s.phase === "PLAYING", 8000);
    const p2PlayingP = waitForEvent(c2.wsClient, "ROOM_STATE_SNAPSHOT", (s) => s.phase === "PLAYING", 8000);
    c1.wsClient.sendRoomReady(battleId);
    c2.wsClient.sendRoomReady(battleId);
    const [p1Play, p2Play] = await Promise.all([p1PlayingP, p2PlayingP]);
    assert.equal("correctAnswer" in p1Play.payload.currentQuestion, false);
    assert.equal("correctAnswer" in p2Play.payload.currentQuestion, false);

    // P1 answers Q1, then disconnects mid-match & auto-reconnects via SYNC_REQ
    const q1 = p1Play.payload.currentQuestion;
    const p1Ack1P = waitForEvent(c1.wsClient, "ANSWER_ACK", (a) => a.questionIndex === 1 && a.accepted, 5000);
    const p1SnapQ2P = waitForEvent(c1.wsClient, "ROOM_STATE_SNAPSHOT", (s) => s.self.currentQuestionIndex === 2, 5000);
    c1.wsClient.submitAnswer(battleId, q1.questionIndex, solvePromptDeterministically(q1.prompt));
    await Promise.all([p1Ack1P, p1SnapQ2P]);

    const p1ReconnectedSnapP = waitForEvent(
      c1.wsClient,
      "ROOM_STATE_SNAPSHOT",
      (s) => s.phase === "PLAYING" && s.self && s.self.connected === true && s.self.currentQuestionIndex === 2,
      8000
    );
    c1.dropActiveSockets();
    const reconSnap = await p1ReconnectedSnapP;

    // P1 finishes remaining questions Q2..Q5 -> GAME_OVER for both players
    const over1P = waitForEvent(c1.wsClient, "GAME_OVER", () => true, 12000);
    const over2P = waitForEvent(c2.wsClient, "GAME_OVER", () => true, 12000);

    let currentQ = reconSnap.payload.currentQuestion;
    while (currentQ && currentQ.questionIndex <= 5) {
      const expectedIdx = currentQ.questionIndex;
      const nextWait = waitForEvent(
        c1.wsClient,
        "ROOM_STATE_SNAPSHOT",
        (s) => s.phase !== "PLAYING" || s.self.currentQuestionIndex > expectedIdx,
        5000
      );
      // Respect the server's 5 frames/sec WS anti-flood limit after AUTH + SYNC_REQ
      await new Promise((r) => setTimeout(r, 300));
      c1.wsClient.submitAnswer(battleId, expectedIdx, solvePromptDeterministically(currentQ.prompt));
      const { payload: nextSnap } = await nextWait;
      if (nextSnap.phase !== "PLAYING") break;
      currentQ = nextSnap.currentQuestion;
    }

    const [go1, go2] = await Promise.all([over1P, over2P]);
    assert.equal(go1.payload.battleId, battleId);
    assert.equal(go2.payload.battleId, battleId);
    assert.equal(go1.payload.winnerId, String(u1.user.userId));
    assert.equal(go1.payload.rated, true);

    const hist1 = c1.battleLogic.normalizePagination(await c1.api.getHistory(1, 5));
    assert.ok(hist1.items.some((h) => String(h.battleId) === String(battleId) && h.result === "WIN"));
    const lb = await c1.api.getLeaderboard(20);
    assert.equal(lb.ready, true);
  } finally {
    c1.wsClient.disconnect();
    c2.wsClient.disconnect();
    c1.cleanup();
    c2.cleanup();
  }
});

test("Joint FE<->BE 6: 8s BOT_PRACTICE fallback via ws-client.js + play/surrender -> unrated GAME_OVER", { skip: !LIVE }, async () => {
  const ctx = createWxClientContext("bot");
  try {
    const tag = `e2e_bot_${Date.now()}`;
    const login = await ctx.api.mockLogin(tag, "JointBotP1");
    ctx.storage.setTokens({ accessToken: login.accessToken, refreshToken: login.refreshToken });

    await ctx.wsClient.connect();
    const readyOpenP = waitForEvent(ctx.wsClient, "ROOM_READY_TO_OPEN", () => true, 14000);
    const ticketId = `e2e-bot-t-${Date.now()}`;
    await ctx.wsClient.joinMatch(1, ticketId);

    const openEvt = await readyOpenP;
    const bid = openEvt.payload.battleId;
    assert.equal(openEvt.payload.roomSnapshot.battleType, "BOT_PRACTICE");

    const playingP = waitForEvent(ctx.wsClient, "ROOM_STATE_SNAPSHOT", (s) => s.phase === "PLAYING", 8000);
    ctx.wsClient.sendRoomReady(bid);
    await playingP;

    const overP = waitForEvent(ctx.wsClient, "GAME_OVER", () => true, 12000);
    ctx.wsClient.sendSurrender(bid);
    const go = await overP;
    assert.equal(go.payload.battleId, bid);
    assert.equal(go.payload.rated, false);
    assert.equal(go.payload.finishReason, "SURRENDER");
  } finally {
    ctx.wsClient.disconnect();
    ctx.cleanup();
  }
});
