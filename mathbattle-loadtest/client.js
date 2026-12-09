'use strict';

/**
 * client.js — zero-dependency REST + WebSocket virtual-user client for the
 * MathBattle load/stress harness.
 *
 * Uses Node 22 built-ins only (global fetch, global WebSocket, timers, crypto).
 * Mirrors the production wire protocol exactly:
 *   - REST envelope: ApiResponse { code, message, data, timestamp } (code === 0 is success)
 *   - WS envelope:   { type, actionId, timestamp, battleId?, data? }
 *
 * Exported for the offline unit tests:
 *   LatencyStats, percentiles, checkInvariants, AI_LEAK_PATTERNS, VirtualUser
 */

const { randomUUID } = require('crypto');

// ---------------------------------------------------------------------------
// Latency statistics
// ---------------------------------------------------------------------------

function percentiles(sorted, p) {
  const n = sorted.length;
  if (n === 0) return null;
  if (n === 1) return sorted[0];
  const rank = Math.ceil((p / 100) * n);
  const idx = Math.max(0, Math.min(n - 1, rank - 1));
  return sorted[idx];
}

class LatencyStats {
  constructor() {
    this.samples = [];
  }

  record(ms) {
    if (Number.isFinite(ms) && ms >= 0) {
      this.samples.push(ms);
    }
    return this;
  }

  get count() {
    return this.samples.length;
  }

  sorted() {
    return this.samples.slice().sort((a, b) => a - b);
  }

  get min() {
    const s = this.samples;
    return s.length ? Math.min(...s) : null;
  }

  get max() {
    const s = this.samples;
    return s.length ? Math.max(...s) : null;
  }

  get avg() {
    const s = this.samples;
    if (!s.length) return null;
    let sum = 0;
    for (const v of s) sum += v;
    return sum / s.length;
  }

  percentile(p) {
    return percentiles(this.sorted(), p);
  }

  get p50() {
    return this.percentile(50);
  }

  get p95() {
    return this.percentile(95);
  }

  get p99() {
    return this.percentile(99);
  }

  summary() {
    return {
      count: this.count,
      min: this.min,
      avg: this.avg === null ? null : round2(this.avg),
      p50: this.p50 === null ? null : round2(this.p50),
      p95: this.p95 === null ? null : round2(this.p95),
      p99: this.p99 === null ? null : round2(this.p99),
      max: this.max,
    };
  }

  reset() {
    this.samples = [];
  }
}

function round2(v) {
  return Math.round(v * 100) / 100;
}

// ---------------------------------------------------------------------------
// Invariant checker (zero AI / bot identity leaks)
// ---------------------------------------------------------------------------

const AI_LEAK_PATTERNS = ['AI 陪练', 'AI陪练', 'AI 对手', '🤖', '·AI'];

function checkInvariants(value) {
  if (value === null || value === undefined) return { ok: true, violations: [] };
  const text = typeof value === 'string' ? value : safeStringify(value);
  const violations = [];
  for (const p of AI_LEAK_PATTERNS) {
    if (text.includes(p)) violations.push(p);
  }
  return { ok: violations.length === 0, violations };
}

function safeStringify(value) {
  try {
    return JSON.stringify(value);
  } catch (e) {
    return String(value);
  }
}

// ---------------------------------------------------------------------------
// Virtual user
// ---------------------------------------------------------------------------

const DEFAULT_CAPABILITIES = ['HANDWRITING_17'];

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

class VirtualUser {
  /**
   * @param {object} opts { id, runId, host, httpPort, wsPort, capabilities, verbose }
   */
  constructor(opts = {}) {
    this.id = opts.id;
    this.runId = opts.runId || 'run';
    this.baseUrl = `http://${opts.host || '127.0.0.1'}:${opts.httpPort || 8080}`;
    this.wsUrl = `ws://${opts.host || '127.0.0.1'}:${opts.wsPort || 8081}/ws`;
    this.capabilities = Array.isArray(opts.capabilities) && opts.capabilities.length
      ? opts.capabilities
      : DEFAULT_CAPABILITIES;
    this.verbose = !!opts.verbose;

    this.mockUserKey = `loadtest-vu-${this.runId}-${this.id}`;

    this.tokens = { accessToken: null, refreshToken: null };
    this.userId = null;
    this.profile = null;

    // WS state
    this.ws = null;
    this.wsOpen = false;
    this.sessionGen = null;
    this.capabilityRev = null;
    this.runtimeGen = null;
    this._inbox = [];
    this._waiters = [];
    this._sendTimes = [];
    this.idCounter = 0;
    this.heartbeatTimer = null;

    // Metrics
    this.restStats = new Map(); // op -> LatencyStats
    this.restRequests = 0;
    this.restFailures = 0;
    this.wsSent = 0;
    this.wsReceived = 0;
    this.wsErrors = 0;
    this.wsConnects = 0;
    this.invariantViolations = []; // { source, patterns }
    this.errors = []; // { op, message }
  }

  log(...args) {
    if (this.verbose) console.log(`[vu:${this.id}]`, ...args);
  }

  // -------------------------------------------------------------------------
  // REST with timing instrumentation
  // -------------------------------------------------------------------------

  async rest(method, path, opts = {}) {
    const op = opts.op || `${method} ${path}`;
    const headers = { 'Content-Type': 'application/json' };
    if (opts.auth !== false && this.tokens.accessToken) {
      headers.Authorization = 'Bearer ' + this.tokens.accessToken;
    }
    if (opts.headers) Object.assign(headers, opts.headers);

    const start = process.hrtime.bigint();
    this.restRequests += 1;
    this._ensureStat(op);

    let res;
    try {
      res = await fetch(this.baseUrl + path, {
        method,
        headers,
        body: opts.body !== undefined ? JSON.stringify(opts.body) : undefined,
        signal: opts.timeoutMs ? AbortSignal.timeout(opts.timeoutMs) : undefined,
      });
    } catch (e) {
      const ms = Number(process.hrtime.bigint() - start) / 1e6;
      this.restStats.get(op).record(ms);
      this.restFailures += 1;
      this.errors.push({ op, message: `network: ${e && e.message}` });
      throw e;
    }

    const text = await res.text();
    let json = null;
    try {
      json = text ? JSON.parse(text) : null;
    } catch (e) {
      json = null;
    }

    const ms = Number(process.hrtime.bigint() - start) / 1e6;
    this.restStats.get(op).record(ms);

    // Invariant scan on every REST payload.
    this.scanInvariants(json, op);

    const code = json && typeof json.code === 'number' ? json.code : -1;
    const ok = res.ok && code === 0;
    if (!ok) {
      this.restFailures += 1;
      this.errors.push({ op, message: `http:${res.status} code:${code} ${json ? json.message || '' : ''}`.trim() });
    }
    return { ok, httpStatus: res.status, code, json };
  }

  _ensureStat(op) {
    if (!this.restStats.has(op)) this.restStats.set(op, new LatencyStats());
  }

  scanInvariants(value, source) {
    const { violations } = checkInvariants(value);
    if (violations.length) {
      this.invariantViolations.push({ source, patterns: violations });
    }
  }

  // ---- Convenience REST wrappers ----

  async mockLogin(username) {
    return this.rest('POST', '/api/v1/auth/mock-login', {
      op: 'auth.mock-login',
      auth: false,
      body: { mockUserKey: this.mockUserKey, username: username !== undefined ? username : '' },
    });
  }

  async refresh() {
    return this.rest('POST', '/api/v1/auth/refresh', {
      op: 'auth.refresh',
      auth: false,
      body: { refreshToken: this.tokens.refreshToken },
    });
  }

  async getProfile() {
    return this.rest('GET', '/api/v1/user/profile', { op: 'user.profile.get' });
  }

  async updateProfile(body) {
    return this.rest('PUT', '/api/v1/user/profile', { op: 'user.profile.put', body });
  }

  async getStats() {
    return this.rest('GET', '/api/v1/user/stats', { op: 'user.stats' });
  }

  async getHistory(page = 1, pageSize = 10) {
    return this.rest('GET', `/api/v1/user/history?page=${page}&pageSize=${pageSize}`, { op: 'user.history' });
  }

  async getCategories() {
    return this.rest('GET', '/api/v1/game/categories', { op: 'game.categories', auth: false });
  }

  async getLeaderboard(limit = 50) {
    return this.rest('GET', `/api/v1/game/leaderboard?limit=${limit}`, { op: 'game.leaderboard' });
  }

  async getModelLatest() {
    return this.rest('GET', '/api/v1/model/latest', { op: 'model.latest', auth: false });
  }

  async startPractice(modeId, count = 5, capabilities) {
    const qs = `modeId=${modeId}&count=${count}` + (capabilities && capabilities.length ? `&capabilities=${capabilities.join(',')}` : '');
    return this.rest('GET', `/api/v1/game/practice/start?${qs}`, { op: 'game.practice.start' });
  }

  async practiceAnswer(sessionId, questionIndex, answer) {
    return this.rest('POST', '/api/v1/game/practice/answer', {
      op: 'game.practice.answer',
      body: { sessionId, questionIndex, answer },
    });
  }

  async practiceCheck(sessionId, answers) {
    return this.rest('POST', '/api/v1/game/practice/check', {
      op: 'game.practice.check',
      body: { sessionId, answers },
    });
  }

  async getErrorbookStats() {
    return this.rest('GET', '/api/v1/errorbook/stats', { op: 'errorbook.stats' });
  }

  async getErrorbookList(modeId, page = 1, pageSize = 10) {
    const qs = (modeId !== undefined && modeId !== null ? `modeId=${modeId}&` : '') + `page=${page}&pageSize=${pageSize}`;
    return this.rest('GET', `/api/v1/errorbook/list?${qs}`, { op: 'errorbook.list' });
  }

  async deleteErrorbook(fingerprint) {
    return this.rest('DELETE', `/api/v1/errorbook/${encodeURIComponent(fingerprint)}`, { op: 'errorbook.delete' });
  }

  async getActiveBattle(ticketId) {
    const qs = ticketId ? `?ticketId=${encodeURIComponent(ticketId)}` : '';
    return this.rest('GET', `/api/v1/battle/active${qs}`, { op: 'battle.active' });
  }

  async getHealth() {
    return this.rest('GET', '/actuator/health', { op: 'health', auth: false });
  }

  // -------------------------------------------------------------------------
  // WebSocket
  // -------------------------------------------------------------------------

  async openWs() {
    if (this.ws && this.ws.readyState === 1) return;
    this.wsConnects += 1;
    await new Promise((resolve, reject) => {
      const ws = new WebSocket(this.wsUrl);
      this.ws = ws;
      const t = setTimeout(() => {
        reject(new Error('ws open timeout'));
        try { ws.close(); } catch (e) { /* ignore */ }
      }, 8000);

      // Guard every event against a superseded socket: a previous socket's
      // close event may fire after we have already opened a new one, and must
      // not corrupt the new socket's state or reject its waiters.
      const isCurrent = () => this.ws === ws;

      ws.addEventListener('open', () => {
        clearTimeout(t);
        if (isCurrent()) this.wsOpen = true;
        resolve();
      });
      ws.addEventListener('message', (ev) => {
        if (isCurrent()) this._onWsMessage(ev);
      });
      ws.addEventListener('close', (ev) => {
        if (isCurrent()) {
          this.wsOpen = false;
          this._settleWaitersOnClose(ev);
        }
      });
      ws.addEventListener('error', () => {
        if (isCurrent()) this.wsErrors += 1;
      });
    });
  }

  _onWsMessage(ev) {
    this.wsReceived += 1;
    let msg;
    try {
      msg = JSON.parse(typeof ev.data === 'string' ? ev.data : ev.data.toString());
    } catch (e) {
      return;
    }
    this.scanInvariants(msg, `ws:${msg && msg.type}`);
    if (msg && msg.type === 'ERROR') this.wsErrors += 1;
    if (msg && msg.type === 'KICKED') this.wsErrors += 1;

    // Prune pure-noise frames so the inbox stays bounded.
    if (msg && (msg.type === 'PONG' || msg.type === 'HEARTBEAT')) {
      // still dispatch to waiters first
      this._dispatchToWaiters(msg);
      return;
    }
    this._inbox.push(msg);
    if (this._inbox.length > 500) this._inbox.shift();
    this._dispatchToWaiters(msg);
  }

  _dispatchToWaiters(msg) {
    for (let i = 0; i < this._waiters.length; i++) {
      const w = this._waiters[i];
      let matched = false;
      try {
        matched = w.predicate(msg);
      } catch (e) {
        matched = false;
      }
      if (matched) {
        this._waiters.splice(i, 1);
        clearTimeout(w.timer);
        w.resolve(msg);
        return;
      }
    }
  }

  _settleWaitersOnClose(ev) {
    const waiters = this._waiters.splice(0, this._waiters.length);
    for (const w of waiters) {
      clearTimeout(w.timer);
      w.reject(new Error('ws closed ' + (ev && ev.code !== undefined ? ev.code : '')));
    }
  }

  /**
   * Wait for a message matching predicate. First scans the buffered inbox, then
   * waits for a live frame.
   */
  waitFor(predicate, timeoutMs = 15000) {
    const idx = this._inbox.findIndex((m) => {
      try { return predicate(m); } catch (e) { return false; }
    });
    if (idx >= 0) return Promise.resolve(this._inbox.splice(idx, 1)[0]);

    return new Promise((resolve, reject) => {
      const waiter = {
        predicate,
        resolve,
        reject,
        timer: setTimeout(() => {
          const i = this._waiters.indexOf(waiter);
          if (i >= 0) this._waiters.splice(i, 1);
          reject(new Error('waitFor timeout'));
        }, timeoutMs),
      };
      this._waiters.push(waiter);
    });
  }

  clearInbox() {
    this._inbox.splice(0, this._inbox.length);
  }

  genId(prefix) {
    this.idCounter += 1;
    return `${prefix}_${Date.now().toString(36)}_${this.idCounter}_${randomUUID().slice(0, 8)}`;
  }

  /**
   * Send a WS frame, throttled to stay strictly under the server's 5 frames/sec
   * inbound rate limiter (sliding 1-second window).
   */
  async send(type, data, opts = {}) {
    if (!this.ws || this.ws.readyState !== 1) {
      throw new Error('ws not open');
    }
    await this._throttleSend();
    const frame = {
      type,
      actionId: opts.actionId || this.genId('act'),
      timestamp: Date.now(),
    };
    if (opts.battleId !== undefined && opts.battleId !== null) {
      frame.battleId = String(opts.battleId);
    }
    if (data !== undefined && data !== null) frame.data = data;
    this.ws.send(JSON.stringify(frame));
    this.wsSent += 1;
    this._sendTimes.push(Date.now());
    return frame.actionId;
  }

  async _throttleSend() {
    const now = Date.now();
    // Drop timestamps older than 1s.
    while (this._sendTimes.length && now - this._sendTimes[0] >= 1000) this._sendTimes.shift();
    while (this._sendTimes.length >= 5) {
      const oldest = this._sendTimes[0];
      const wait = 1000 - (now - oldest) + 20;
      if (wait <= 0) break;
      await sleep(wait);
      const n2 = Date.now();
      while (this._sendTimes.length && n2 - this._sendTimes[0] >= 1000) this._sendTimes.shift();
    }
  }

  async wsLogin() {
    await this.openWs();
    await this.send('AUTH', { token: this.tokens.accessToken, capabilities: this.capabilities });
    const authOk = await this.waitFor((m) => m.type === 'AUTH_OK', 8000);
    this.sessionGen = authOk.data && authOk.data.sessionGen;
    this.capabilityRev = authOk.data && authOk.data.capabilityRev;
    this.runtimeGen = authOk.data && authOk.data.runtimeGen;
    return authOk;
  }

  startHeartbeat(intervalMs = 10000, battleIdFn) {
    this.stopHeartbeat();
    this.heartbeatTimer = setInterval(() => {
      if (this.ws && this.ws.readyState === 1) {
        this.send('HEARTBEAT', undefined, { battleId: battleIdFn ? battleIdFn() : undefined }).catch(() => {});
      }
    }, intervalMs);
  }

  stopHeartbeat() {
    if (this.heartbeatTimer) {
      clearInterval(this.heartbeatTimer);
      this.heartbeatTimer = null;
    }
  }

  closeWs() {
    this.stopHeartbeat();
    if (this.ws) {
      try { this.ws.close(); } catch (e) { /* ignore */ }
      this.ws = null;
      this.wsOpen = false;
    }
  }

  async teardown() {
    this.closeWs();
  }

  // -------------------------------------------------------------------------
  // Aggregated metric snapshot for reporting
  // -------------------------------------------------------------------------

  restSummary() {
    const out = {};
    for (const [op, stats] of this.restStats.entries()) {
      out[op] = stats.summary();
    }
    return out;
  }

  errorTaxonomy() {
    const buckets = {};
    for (const e of this.errors) {
      const key = e.message.split(' ')[0]; // network: / http:NNN
      buckets[key] = (buckets[key] || 0) + 1;
    }
    return buckets;
  }
}

module.exports = {
  VirtualUser,
  LatencyStats,
  percentiles,
  checkInvariants,
  AI_LEAK_PATTERNS,
  sleep,
  round2,
};
