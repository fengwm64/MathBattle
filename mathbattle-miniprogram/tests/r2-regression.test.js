const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");
const crypto = require("node:crypto");

const ROOT = path.resolve(__dirname, "..");

function createSandboxLoader(overrides = {}) {
  const storageMap = new Map(overrides.initialStorage || []);
  const memFiles = new Map(overrides.initialFiles || []);
  const cache = new Map();

  const wx = {
    env: { USER_DATA_PATH: "/mock-user-data" },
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
      return {
        access({ path: p, success, fail }) {
          if (memFiles.has(p)) success && success();
          else fail && fail({ errMsg: "not found" });
        },
        getFileInfo({ filePath, success, fail }) {
          if (!memFiles.has(filePath)) {
            fail && fail({ errMsg: "not found" });
            return;
          }
          const buf = memFiles.get(filePath);
          const digest = crypto.createHash("sha256").update(buf).digest("hex");
          success && success({ size: buf.length, digest });
        },
        unlink({ filePath, success }) {
          memFiles.delete(filePath);
          success && success();
        },
        saveFile({ tempFilePath, filePath, success, fail }) {
          if (!memFiles.has(tempFilePath)) {
            fail && fail({ errMsg: "missing temp" });
            return;
          }
          memFiles.set(filePath, memFiles.get(tempFilePath));
          success && success({ savedFilePath: filePath });
        }
      };
    },
    downloadFile(opts) {
      if (overrides.downloadFile) return overrides.downloadFile(opts, memFiles);
      const bytes = Buffer.from("default-onnx-bytes");
      memFiles.set("/tmp/dl.onnx", bytes);
      setImmediate(() => opts.success && opts.success({ statusCode: 200, tempFilePath: "/tmp/dl.onnx" }));
      return { onProgressUpdate() {} };
    },
    connectSocket(opts) {
      return overrides.connectSocket(opts);
    },
    request(opts) {
      return overrides.request(opts);
    },
    showToast() {},
    showModal() {},
    showLoading() {},
    hideLoading() {},
    reLaunch() {},
    ...(overrides.wxExtra || {})
  };

  let registeredPage = null;
  const appInstance = {
    globalData: {},
    storage: null,
    config: null,
    api: null,
    wsClient: null,
    modelManager: null
  };

  const sandbox = {
    console,
    Buffer,
    URL,
    TextEncoder,
    TextDecoder,
    Math,
    Date,
    Promise,
    Set,
    Map,
    WeakSet,
    WeakMap,
    Array,
    Object,
    Number,
    String,
    Boolean,
    RegExp,
    JSON,
    Error,
    setTimeout: overrides.setTimeout || setTimeout,
    clearTimeout: overrides.clearTimeout || clearTimeout,
    setInterval: overrides.setInterval || setInterval,
    clearInterval: overrides.clearInterval || clearInterval,
    wx,
    App(cfg) {
      Object.assign(appInstance, cfg);
      return appInstance;
    },
    Page(cfg) {
      registeredPage = cfg;
      return cfg;
    },
    getApp() {
      return appInstance;
    }
  };
  vm.createContext(sandbox);

  function loadModule(relPath) {
    const absPath = path.resolve(ROOT, relPath);
    if (cache.has(absPath)) return cache.get(absPath).exports;
    if (overrides.moduleMocks && overrides.moduleMocks[relPath]) {
      cache.set(absPath, { exports: overrides.moduleMocks[relPath] });
      return overrides.moduleMocks[relPath];
    }
    const mod = { exports: {} };
    cache.set(absPath, mod);
    const code = fs.readFileSync(absPath, "utf8");
    const localRequire = (req) => {
      if (req.startsWith(".")) {
        return loadModule(path.relative(ROOT, path.resolve(path.dirname(absPath), req)));
      }
      return require(req);
    };
    const fn = vm.runInContext(`(function(exports, require, module, __filename, __dirname){\n${code}\n})`, sandbox, {
      filename: absPath
    });
    fn(mod.exports, localRequire, mod, absPath, path.dirname(absPath));
    return mod.exports;
  }

  return { loadModule, appInstance, getRegisteredPage: () => registeredPage, memFiles, storageMap, wx };
}

test("R2 P1-5: model-manager rejects manifests missing sha256, labelMapVersion, or sizeBytes>0", async () => {
  const payload = Buffer.from("mock-mobilenet-v3-model-payload");
  const validSha = crypto.createHash("sha256").update(payload).digest("hex");

  let nextManifest;
  const loader = createSandboxLoader({
    downloadFile(opts, memFiles) {
      memFiles.set("/tmp/model.onnx", payload);
      setImmediate(() => opts.success && opts.success({ statusCode: 200, tempFilePath: "/tmp/model.onnx" }));
      return {};
    },
    moduleMocks: {
      "utils/api.js": {
        getLatestModel: async () => nextManifest
      }
    }
  });

  const modelManager = loader.loadModule("utils/model-manager.js");
  const storage = loader.loadModule("utils/storage.js");

  nextManifest = { url: "https://x/m.onnx", filename: "m.onnx", version: "2.0", sizeBytes: payload.length };
  await assert.rejects(() => modelManager.ensureModelReady(), /标签映射|labelMapVersion/i);

  nextManifest = {
    url: "https://x/m.onnx",
    filename: "m.onnx",
    version: "2.0",
    labelMapVersion: "mobilenetv3-17cls-v2",
    sizeBytes: payload.length
  };
  await assert.rejects(() => modelManager.ensureModelReady(), /SHA-256/i);

  nextManifest = {
    url: "https://x/m.onnx",
    filename: "m.onnx",
    version: "2.0",
    labelMapVersion: "mobilenetv3-17cls-v2",
    sha256: validSha,
    sizeBytes: 0
  };
  await assert.rejects(() => modelManager.ensureModelReady(), /SHA-256|大小/i);

  assert.equal(
    modelManager.isModelMetaVerified({
      modelPath: "/mock-user-data/m.onnx",
      labelMapVersion: "mobilenetv3-17cls-v2",
      sha256: validSha,
      sizeBytes: 0
    }),
    false
  );

  nextManifest = {
    url: "https://x/m.onnx",
    filename: "m.onnx",
    version: "2.0",
    labelMapVersion: "mobilenetv3-17cls-v2",
    sha256: validSha,
    sizeBytes: payload.length
  };
  const ok = await modelManager.ensureModelReady();
  assert.equal(ok.cached, false);
  assert.equal(modelManager.isModelMetaVerified(storage.getModelMeta()), true);
});

test("R2 P1-2 & P1-3: ws-client keeps auto-reconnect after refresh+transient failure and drops open socket on 503 INCARNATION", async () => {
  const timers = [];
  let timerSeq = 1;
  let refreshCalls = 0;
  let socketAttempt = 0;
  const tasks = [];

  const loader = createSandboxLoader({
    setTimeout(fn, ms) {
      const id = timerSeq++;
      timers.push({ id, fn, ms, cleared: false });
      return id;
    },
    clearTimeout(id) {
      const t = timers.find((x) => x.id === id);
      if (t) t.cleared = true;
    },
    setInterval() {
      return timerSeq++;
    },
    clearInterval() {},
    moduleMocks: {
      "utils/api.js": {
        refreshAccessToken: async () => {
          refreshCalls += 1;
          loader.storage.setTokens({ accessToken: "tok-new", refreshToken: "rt-new" });
          return { accessToken: "tok-new" };
        },
        getActiveBattle: async () => ({ state: "NOT_FOUND" })
      }
    },
    connectSocket(opts) {
      socketAttempt += 1;
      const attempt = socketAttempt;
      const task = {
        _handlers: {},
        sent: [],
        onOpen(fn) {
          this._handlers.open = fn;
        },
        onMessage(fn) {
          this._handlers.message = fn;
        },
        onClose(fn) {
          this._handlers.close = fn;
        },
        onError(fn) {
          this._handlers.error = fn;
        },
        send(p) {
          this.sent.push(JSON.parse(p.data));
        },
        close() {}
      };
      tasks.push(task);

      if (attempt === 3) {
        // Attempt 3: connect() called right after 401 refresh succeeds -> fails cleanly via fail without onClose
        setImmediate(() => opts.fail && opts.fail({ errMsg: "transient connect fail" }));
      } else {
        setImmediate(() => task._handlers.open && task._handlers.open());
      }
      return task;
    }
  });

  loader.storage = loader.loadModule("utils/storage.js");
  loader.storage.setTokens({ accessToken: "tok-1", refreshToken: "rt-1" });
  const wsClient = loader.loadModule("utils/ws-client.js");

  // 1. Initial connection succeeds with AUTH_OK
  const p1 = wsClient.connect();
  await new Promise((r) => setImmediate(r));
  tasks[0]._handlers.message({
    data: JSON.stringify({
      type: "AUTH_OK",
      data: { userId: "101", sessionGen: "sg-1", capabilityRev: "1", runtimeGen: "5" }
    })
  });
  await p1;

  // 2. Server sends 503 INCARNATION_MISMATCH on the open socket (P1-R2-3)
  let sawErrorCode = null;
  wsClient.on("ERROR", (err) => {
    sawErrorCode = err.code;
  });
  tasks[0]._handlers.message({
    data: JSON.stringify({
      type: "ERROR",
      data: { code: 503, message: "匹配入队失败: INCARNATION_MISMATCH" }
    })
  });
  assert.equal(sawErrorCode, 503);

  // Trigger the scheduled reconnect timer (attempt 2), return 401 once, refresh succeeds, then attempt 3 fails transiently
  const pendingReconnect = timers.filter((t) => !t.cleared && t.ms >= 500);
  assert.equal(pendingReconnect.length, 1, "503 INCARNATION must schedule reconnect");
  const reconnectPromise = pendingReconnect[0].fn();
  await new Promise((r) => setImmediate(r));
  tasks[1]._handlers.message({
    data: JSON.stringify({
      type: "ERROR",
      data: { code: 401, message: "Token expired" }
    })
  });
  await new Promise((r) => setImmediate(r));
  await new Promise((r) => setImmediate(r));
  await assert.doesNotReject(async () => {
    // connect()'s catch in scheduleReconnect handles the transient reject; check a new reconnect timer WAS scheduled!
    await reconnectPromise;
  });
  assert.equal(refreshCalls, 1);

  const afterTransientFail = timers.filter((t) => !t.cleared && t.ms >= 500 && t.id > pendingReconnect[0].id);
  assert.equal(
    afterTransientFail.length,
    1,
    "Transient failure after successful refresh must keep shouldAutoReconnect enabled and schedule retry"
  );
  wsClient.disconnect();
});

test("R2 P1-4: battle page enters SETTLING from ROOM_STATE_SNAPSHOT alone and polls >10 times until CONFIRMED", async () => {
  const scheduledTimeouts = [];
  let timerId = 1;
  let activeCalls = 0;

  const loader = createSandboxLoader({
    setTimeout(fn, ms) {
      const id = timerId++;
      scheduledTimeouts.push({ id, fn, ms, cleared: false });
      return id;
    },
    clearTimeout(id) {
      const entry = scheduledTimeouts.find((t) => t.id === id);
      if (entry) entry.cleared = true;
    },
    setInterval() {
      return timerId++;
    },
    clearInterval() {},
    moduleMocks: {
      "pages/battle/utils/inference.js": {
        LABEL_MAP_VERSION: "mobilenetv3-17cls-v2",
        initInference() {},
        destroyInference() {}
      },
      "pages/battle/utils/handwriting.js": { init() {}, destroy() {} },
      "pages/battle/utils/scratchpad.js": { init() {}, destroy() {} }
    }
  });

  loader.loadModule("utils/battle-logic.js");
  loader.loadModule("pages/battle/battle.js");
  const pageDef = loader.getRegisteredPage();

  const page = {
    ...pageDef,
    data: JSON.parse(JSON.stringify(pageDef.data)),
    setData(patch) {
      for (const [k, v] of Object.entries(patch)) {
        this.data[k] = v;
      }
    }
  };

  let modalTitle = null;
  let initInferenceCalls = 0;
  loader.wx.showModal = (opts) => {
    modalTitle = opts.title;
  };
  loader.appInstance.config = { audioEnabled: false };
  loader.appInstance.storage = {
    getUserProfile: () => ({ userId: "101", username: "Tester" }),
    getModelMeta: () => ({ modelPath: "/mock-user-data/unverified.onnx", labelMapVersion: "mobilenetv3-17cls-v2" }),
    getScratchpadBtnPos: () => null
  };
  loader.loadModule("utils/model-manager.js");
  loader.appInstance.modelManager = loader.loadModule("utils/model-manager.js");
  // Spy on initInference to verify unverified cached modelMeta does NOT initialize inference
  loader.loadModule("pages/battle/utils/inference.js").initInference = () => {
    initInferenceCalls += 1;
  };
  loader.appInstance.api = {
    getActiveBattle: async () => {
      activeCalls += 1;
      if (activeCalls < 12) {
        return { state: "SETTLING", battleId: "999" };
      }
      return {
        state: "CONFIRMED",
        battleId: "999",
        outcome: {
          battleId: "999",
          status: "FINISHED",
          finishReason: "COMPLETED",
          winnerId: "101",
          p1UserId: "101",
          p1Score: 5,
          p2Score: 3,
          rated: true,
          p1RatingDelta: 15.5,
          p2RatingDelta: -15.5
        }
      };
    }
  };
  loader.appInstance.wsClient = {
    on: () => () => {},
    connect: async () => ({ userId: "101" }),
    getSessionInfo: () => ({ userId: "101" }),
    sendSyncReq() {},
    markBattleTerminal() {}
  };

  await page.onLoad({ mode: "ranked", ticketId: "tkt-1" });
  await new Promise((r) => setImmediate(r));
  assert.equal(initInferenceCalls, 0, "Unverified modelMeta must not invoke initInference");
  page.applyRoomSnapshot({
    battleId: "999",
    roomVersion: "7",
    phase: "SETTLING",
    serverTimeMs: Date.now(),
    self: { username: "Tester", score: 5, connected: true },
    opponent: { username: "Opp", score: 3, connected: true }
  });
  assert.equal(page.data.roomPhase, "SETTLING");

  // Advance poll timer 12 times (beyond the previous cap of 10)
  for (let step = 0; step < 12 && !page.data.isGameFinished; step += 1) {
    const activeTimer = [...scheduledTimeouts].reverse().find((t) => !t.cleared && t.ms >= 800);
    assert.ok(activeTimer, `Expected poll timer at step ${step}`);
    activeTimer.cleared = true;
    await activeTimer.fn();
  }

  assert.equal(activeCalls, 12);
  assert.equal(page.data.isGameFinished, true);
  assert.equal(page.data.roomPhase, "FINISHED");
  assert.equal(modalTitle, "恭喜你获胜！");
});

test("R3-1: synchronous wx.connectSocket fail rejects without TDZ hang, closes task, and schedules reconnect", async () => {
  const timers = [];
  let timerSeq = 1;
  let closedCount = 0;
  let attempt = 0;
  const tasks = [];

  const loader = createSandboxLoader({
    setTimeout(fn, ms) {
      const id = timerSeq++;
      timers.push({ id, fn, ms, cleared: false });
      return id;
    },
    clearTimeout(id) {
      const t = timers.find((x) => x.id === id);
      if (t) t.cleared = true;
    },
    setInterval() {
      return timerSeq++;
    },
    clearInterval() {},
    moduleMocks: {
      "utils/api.js": {
        refreshAccessToken: async () => ({ accessToken: "tok-r3" }),
        getActiveBattle: async () => ({ state: "NOT_FOUND" })
      }
    },
    connectSocket(opts) {
      attempt += 1;
      const task = {
        _handlers: {},
        onOpen(fn) { this._handlers.open = fn; },
        onMessage(fn) { this._handlers.message = fn; },
        onClose(fn) { this._handlers.close = fn; },
        onError(fn) { this._handlers.error = fn; },
        send() {},
        close() { closedCount += 1; }
      };
      tasks.push(task);

      if (attempt === 1) {
        setImmediate(() => task._handlers.open && task._handlers.open());
      } else if (attempt === 2) {
        // Trigger opts.fail SYNCHRONOUSLY before connectSocket returns!
        opts.fail && opts.fail({ errMsg: "sync fail before return" });
      } else {
        setImmediate(() => opts.fail && opts.fail({ errMsg: "retry attempt failed" }));
      }
      return task;
    }
  });

  loader.storage = loader.loadModule("utils/storage.js");
  loader.storage.setTokens({ accessToken: "tok-r3", refreshToken: "rt-r3" });
  const wsClient = loader.loadModule("utils/ws-client.js");

  // Connect & authenticate first so shouldAutoReconnect=true
  const p1 = wsClient.connect();
  await new Promise((r) => setImmediate(r));
  tasks[0]._handlers.message({
    data: JSON.stringify({
      type: "AUTH_OK",
      data: { userId: "101", sessionGen: "sg-1", capabilityRev: "1", runtimeGen: "5" }
    })
  });
  await p1;

  // Drop active connection -> triggers reconnectAttempt=1 timer
  tasks[0]._handlers.close({ code: 1006, reason: "net_drop" });
  const t1 = timers.filter((t) => !t.cleared && t.ms >= 500);
  assert.equal(t1.length, 1);

  // Firing reconnect timer triggers attempt 2 where connectSocket calls fail() synchronously
  await t1[0].fn();
  assert.ok(closedCount >= 1, "Task returned after sync fail must be closed cleanly");

  // Verify attempt 2 scheduled reconnectAttempt=2 AND calling connect() directly does NOT reuse stuck promise
  const t2 = timers.filter((t) => !t.cleared && t.ms >= 500 && t.id > t1[0].id);
  assert.equal(t2.length, 1, "Synchronous connectSocket fail must still schedule next reconnect");
  await assert.rejects(() => wsClient.connect(), /retry attempt failed/i);
  wsClient.disconnect();
});

test("R3-3: tampered cached ONNX file fails verifyCachedModel(), clears storage, and skips inference on battle page", async () => {
  const goodBytes = Buffer.from("valid-mobilenet-v3-bytes-123456");
  const validSha = crypto.createHash("sha256").update(goodBytes).digest("hex");

  const loader = createSandboxLoader({
    downloadFile(opts, memFiles) {
      memFiles.set("/tmp/model-r3.onnx", goodBytes);
      setImmediate(() => opts.success && opts.success({ statusCode: 200, tempFilePath: "/tmp/model-r3.onnx" }));
      return {};
    },
    moduleMocks: {
      "utils/api.js": {
        getLatestModel: async () => ({
          url: "https://x/m.onnx",
          filename: "m.onnx",
          version: "3.0",
          labelMapVersion: "mobilenetv3-17cls-v2",
          sha256: validSha,
          sizeBytes: goodBytes.length
        })
      },
      "pages/battle/utils/handwriting.js": { init() {}, destroy() {} },
      "pages/battle/utils/scratchpad.js": { init() {}, destroy() {} }
    }
  });

  const storage = loader.loadModule("utils/storage.js");
  const modelManager = loader.loadModule("utils/model-manager.js");
  const inference = loader.loadModule("pages/battle/utils/inference.js");
  let initCalls = 0;
  inference.initInference = () => {
    initCalls += 1;
  };
  inference.destroyInference = () => {};

  const ready = await modelManager.ensureModelReady();
  assert.equal(await modelManager.verifyCachedModel(), ready.modelPath);

  // Tamper with cached ONNX file on disk (same byte length, altered content)
  loader.memFiles.set(ready.modelPath, Buffer.from("TAMPERED-mobilenet-v3-bytes-999"));
  const recheck = await modelManager.verifyCachedModel();
  assert.equal(recheck, null, "verifyCachedModel must reject altered file");
  assert.equal(storage.getModelMeta(), null, "verifyCachedModel must clear poisoned cached metadata");

  // Also ensure tampered file in battle page (via direct navigation skipping loading.js) does NOT initialize inference
  loader.memFiles.set(ready.modelPath, goodBytes);
  await modelManager.ensureModelReady();
  loader.memFiles.set(ready.modelPath, Buffer.from("TAMPERED-mobilenet-v3-bytes-999"));

  loader.loadModule("utils/battle-logic.js");
  loader.loadModule("pages/battle/battle.js");
  const pageDef = loader.getRegisteredPage();
  const page = {
    ...pageDef,
    data: JSON.parse(JSON.stringify(pageDef.data)),
    setData(patch) { Object.assign(this.data, patch); }
  };
  loader.appInstance.config = { audioEnabled: false };
  loader.appInstance.storage = storage;
  loader.appInstance.modelManager = modelManager;
  loader.appInstance.api = { getActiveBattle: async () => ({ state: "NOT_FOUND" }) };
  loader.appInstance.wsClient = {
    on: () => () => {},
    connect: async () => ({ userId: "101" }),
    getSessionInfo: () => ({ userId: "101" }),
    sendSyncReq() {},
    markBattleTerminal() {}
  };

  page.onLoad({ mode: "ranked", ticketId: "tkt-tamper" });
  await new Promise((r) => setImmediate(r));
  await new Promise((r) => setImmediate(r));
  assert.equal(initCalls, 0, "Tampered ONNX file must never be passed to initInference");
  assert.equal(storage.getModelMeta(), null, "battle verification failure must clear stale metadata");
  page.onUnload();
});
