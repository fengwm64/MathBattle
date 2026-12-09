'use strict';

const { solvePrompt, makeWrongAnswer } = require('./solver.js');

const DEFAULT_CONFIG = {
  apiBaseUrl: 'http://127.0.0.1:8080',
  wsUrl: 'ws://127.0.0.1:8081/ws',
  capabilities: ['HANDWRITING_17'],
  heartbeatIntervalMs: 10000,
  // CRITICAL: refresh the match queue every 5500ms so the server's 8000ms
  // BOT_PRACTICE idle fallback (MatchmakingMatcher.BOT_FALLBACK_WAIT_MS) is
  // never reached for a real-human RANKED_PVP match.
  queueRefreshIntervalMs: 5500,
  queueRefreshGapMs: 100,
  reconnectBaseMs: 500,
  reconnectMaxMs: 4000,
  rejoinDelayMs: 1500,
  wrongRetryDelayMs: 900,
  minAnswerDelayMs: 700,
};

// One bot per ranked playlist (1..5), disguised as regular online players.
const BOT_CONFIGS = [
  { playlistId: 1, mockUserKey: 'ai_deepseek_p1', username: '橘子汽水', avgDelayMs: 2400, accuracy: 0.90 },
  { playlistId: 2, mockUserKey: 'ai_deepseek_p2', username: '晴天小宇', avgDelayMs: 2700, accuracy: 0.92 },
  { playlistId: 3, mockUserKey: 'ai_deepseek_p3', username: '青柠少年', avgDelayMs: 3000, accuracy: 0.92 },
  { playlistId: 4, mockUserKey: 'ai_deepseek_p4', username: '北辰流光', avgDelayMs: 3200, accuracy: 0.90 },
  { playlistId: 5, mockUserKey: 'ai_deepseek_p5', username: '林深见鹿', avgDelayMs: 2800, accuracy: 0.94 },
];

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

/**
 * Drives the "cancel then re-join" queue-refresh cadence while a bot is
 * QUEUED. Exposed as a standalone class (with injectable timers) so its
 * state transitions can be unit-tested deterministically.
 *
 * State flow: idle -> (interval) cancelSent -> (gap) joined -> cancelSent -> ...
 */
class QueueRefreshLoop {
  constructor(opts = {}) {
    this.intervalMs = opts.intervalMs ?? DEFAULT_CONFIG.queueRefreshIntervalMs;
    this.gapMs = opts.gapMs ?? DEFAULT_CONFIG.queueRefreshGapMs;
    this.onCancel = opts.onCancel ?? (() => {});
    this.onJoin = opts.onJoin ?? (() => {});
    this._setInterval = opts.setInterval ?? ((fn, ms) => setInterval(fn, ms));
    this._clearInterval = opts.clearInterval ?? ((h) => clearInterval(h));
    this._setTimeout = opts.setTimeout ?? ((fn, ms) => setTimeout(fn, ms));
    this._clearTimeout = opts.clearTimeout ?? ((h) => clearTimeout(h));

    this.state = 'idle';
    this.cancelCount = 0;
    this.joinCount = 0;
    this._intervalHandle = null;
    this._gapHandle = null;
  }

  start() {
    if (this._intervalHandle !== null) return;
    this._intervalHandle = this._setInterval(() => this._cycle(), this.intervalMs);
  }

  stop() {
    if (this._intervalHandle !== null) {
      this._clearInterval(this._intervalHandle);
      this._intervalHandle = null;
    }
    if (this._gapHandle !== null) {
      this._clearTimeout(this._gapHandle);
      this._gapHandle = null;
    }
  }

  _cycle() {
    this.state = 'cancelSent';
    this.cancelCount += 1;
    this.onCancel();
    this._gapHandle = this._setTimeout(() => this._finishCycle(), this.gapMs);
  }

  _finishCycle() {
    this._gapHandle = null;
    this.state = 'joined';
    this.joinCount += 1;
    this.onJoin();
  }
}

class BotAgent {
  /**
   * @param {object} opts  { playlistId, mockUserKey, username, avgDelayMs,
   *                         accuracy, apiBaseUrl?, wsUrl?, ...overrides }
   */
  constructor(opts) {
    this.playlistId = opts.playlistId;
    this.mockUserKey = opts.mockUserKey;
    this.username = opts.username;
    this.avgDelayMs = opts.avgDelayMs;
    this.accuracy = opts.accuracy;
    this.config = { ...DEFAULT_CONFIG, ...opts };
    this.capabilities = Array.isArray(opts.capabilities)
      ? opts.capabilities
      : DEFAULT_CONFIG.capabilities;

    this.tokens = { accessToken: null, refreshToken: null };
    this.ws = null;
    this.sessionGen = null;

    // 'boot' | 'connecting' | 'authing' | 'queued' | 'in_battle' | 'rejoining'
    this.state = 'boot';
    this.ticketId = null;
    this.activeBattle = null; // { battleId, battleType, rated, phase, ... }
    this.readySent = false;
    this.questionPlan = null; // { qi }
    this.reconnectAttempt = 0;
    this.manualStop = false;
    this.idCounter = 0;

    this.heartbeatTimer = null;
    this.reconnectTimer = null;
    this.queueLoop = new QueueRefreshLoop({
      intervalMs: this.config.queueRefreshIntervalMs,
      gapMs: this.config.queueRefreshGapMs,
      onCancel: () => this._onQueueCancel(),
      onJoin: () => this._onQueueJoin(),
    });
  }

  log(...args) {
    console.log(`[bot:${this.playlistId}:${this.username}]`, ...args);
  }

  // -------------------------------------------------------------------------
  // Lifecycle
  // -------------------------------------------------------------------------

  start() {
    this.log('starting');
    this._runLoop().catch((e) => this.log('run loop error:', e && e.message));
    return this;
  }

  async _runLoop() {
    while (!this.manualStop) {
      try {
        await this.login();
        this.connectWs();
        return; // WS lifecycle (close/error handlers) takes over from here.
      } catch (err) {
        this.log('startup failed:', err && err.message);
        await sleep(this.config.reconnectBaseMs * 4);
      }
    }
  }

  stop() {
    this.manualStop = true;
    this.teardownTimers();
    this.closeWs();
    this.log('stopped');
  }

  teardownTimers() {
    if (this.heartbeatTimer) { clearInterval(this.heartbeatTimer); this.heartbeatTimer = null; }
    if (this.reconnectTimer) { clearTimeout(this.reconnectTimer); this.reconnectTimer = null; }
    if (this.queueLoop) this.queueLoop.stop();
  }

  closeWs() {
    if (this.ws) {
      try { this.ws.close(); } catch (e) { /* ignore */ }
      this.ws = null;
    }
  }

  // -------------------------------------------------------------------------
  // REST auth
  // -------------------------------------------------------------------------

  async login() {
    const res = await fetch(this.config.apiBaseUrl + '/api/v1/auth/mock-login', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ mockUserKey: this.mockUserKey, username: this.username }),
    });
    const body = await res.json();
    if (!res.ok || body.code !== 0 || !body.data) {
      throw new Error('mock-login failed: ' + JSON.stringify(body));
    }
    this.tokens = {
      accessToken: body.data.accessToken,
      refreshToken: body.data.refreshToken,
    };
    const currentName = body.data.user && body.data.user.username;
    if (currentName !== this.username) {
      try {
        const profRes = await fetch(this.config.apiBaseUrl + '/api/v1/user/profile', {
          method: 'PUT',
          headers: {
            'Content-Type': 'application/json',
            Authorization: 'Bearer ' + this.tokens.accessToken,
          },
          body: JSON.stringify({ username: this.username }),
        });
        const profBody = typeof profRes.json === 'function' ? await profRes.json().catch(() => null) : null;
        if (profRes.ok && (!profBody || profBody.code === undefined || profBody.code === 0)) {
          this.log('synced profile username ->', this.username);
        } else {
          this.log('profile rename warn:', profRes.status, JSON.stringify(profBody));
        }
      } catch (syncErr) {
        this.log('profile rename warn:', syncErr && syncErr.message);
      }
    }
    this.log('logged in as', this.username);
  }

  async refreshTokens() {
    if (!this.tokens.refreshToken) throw new Error('no refresh token');
    const res = await fetch(this.config.apiBaseUrl + '/api/v1/auth/refresh', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ refreshToken: this.tokens.refreshToken }),
    });
    const body = await res.json();
    if (!res.ok || body.code !== 0 || !body.data) {
      throw new Error('refresh failed: ' + JSON.stringify(body));
    }
    this.tokens = {
      accessToken: body.data.accessToken,
      refreshToken: body.data.refreshToken,
    };
  }

  // -------------------------------------------------------------------------
  // WebSocket
  // -------------------------------------------------------------------------

  connectWs() {
    if (this.manualStop) return;
    this.state = 'connecting';
    this.log('connecting', this.config.wsUrl);

    let settled = false;
    const ws = new WebSocket(this.config.wsUrl);
    this.ws = ws;

    ws.addEventListener('open', () => {
      this.log('ws open, sending AUTH');
      this.state = 'authing';
      this.send({
        type: 'AUTH',
        data: { token: this.tokens.accessToken, capabilities: this.capabilities },
      });
    });

    ws.addEventListener('message', (ev) => {
      let msg;
      try { msg = JSON.parse(ev.data); } catch (e) { return; }
      Promise.resolve(this.handleMessage(msg)).catch((e) =>
        this.log('handle error:', e && e.message)
      );
    });

    ws.addEventListener('close', (ev) => {
      this.log('ws closed', ev && ev.code, ev && ev.reason);
      if (settled) return;
      settled = true;
      this.teardownTimers();
      this.activeBattle = null;
      this.questionPlan = null;
      this.readySent = false;
      if (!this.manualStop) this.scheduleReconnect();
    });

    ws.addEventListener('error', () => {
      this.log('ws error');
      // 'close' always follows; reconnect is scheduled there.
    });
  }

  scheduleReconnect() {
    if (this.manualStop || this.reconnectTimer) return;
    const base = this.config.reconnectBaseMs * Math.pow(2, Math.min(this.reconnectAttempt, 4));
    const jitter = Math.random() * 0.5 * base;
    const delay = Math.min(this.config.reconnectMaxMs, base + jitter);
    this.reconnectAttempt += 1;
    this.log('reconnect in', Math.round(delay), 'ms');
    this.reconnectTimer = setTimeout(() => {
      this.reconnectTimer = null;
      this.connectWs();
    }, delay);
  }

  // -------------------------------------------------------------------------
  // Outbound frames
  // -------------------------------------------------------------------------

  genId(prefix) {
    this.idCounter += 1;
    return (
      prefix + '_' + Date.now().toString(36) + '_' +
      this.idCounter + '_' + Math.random().toString(36).slice(2, 8)
    );
  }

  send(typeOrFrame, data, opts = {}) {
    const ws = this.ws;
    if (!ws || ws.readyState !== 1) return;
    let type = typeOrFrame;
    let payload = data;
    let frameOpts = opts;
    if (typeOrFrame && typeof typeOrFrame === 'object') {
      type = typeOrFrame.type;
      payload = typeOrFrame.data;
      frameOpts = typeOrFrame;
    }
    const msg = {
      type,
      actionId: frameOpts.actionId || this.genId('act'),
      timestamp: Date.now(),
    };
    if (frameOpts.battleId) msg.battleId = String(frameOpts.battleId);
    if (payload !== undefined && payload !== null) msg.data = payload;
    try {
      ws.send(JSON.stringify(msg));
    } catch (e) {
      this.log('send failed', type, e && e.message);
    }
  }

  // -------------------------------------------------------------------------
  // Queue management
  // -------------------------------------------------------------------------

  joinQueue() {
    if (this.state === 'queued' || !this.ws || this.ws.readyState !== 1) return;
    this.ticketId = this.genId('tkt');
    this.send({
      type: 'MATCH_JOIN',
      data: { playlistId: Number(this.playlistId), ticketId: this.ticketId },
    });
    this.state = 'queued';
    this.startQueueRefresh();
    this.log('joined queue, ticket', this.ticketId);
  }

  startQueueRefresh() {
    this.queueLoop.stop();
    this.queueLoop.start();
  }

  stopQueueRefresh() {
    this.queueLoop.stop();
  }

  _onQueueCancel() {
    if (this.state === 'queued' && this.ticketId) {
      this.send({ type: 'MATCH_CANCEL', data: { ticketId: this.ticketId } });
    }
  }

  _onQueueJoin() {
    if (this.state === 'queued') {
      this.ticketId = this.genId('tkt');
      this.send({
        type: 'MATCH_JOIN',
        data: { playlistId: Number(this.playlistId), ticketId: this.ticketId },
      });
      this.log('queue refresh, new ticket', this.ticketId);
    }
  }

  startHeartbeat() {
    if (this.heartbeatTimer) clearInterval(this.heartbeatTimer);
    this.heartbeatTimer = setInterval(() => {
      if (this.ws && this.ws.readyState === 1) {
        this.send({
          type: 'HEARTBEAT',
          battleId: this.activeBattle ? this.activeBattle.battleId : undefined,
        });
      }
    }, this.config.heartbeatIntervalMs);
  }

  // -------------------------------------------------------------------------
  // Inbound messages
  // -------------------------------------------------------------------------

  async handleMessage(msg) {
    const { type, data } = msg;
    switch (type) {
      case 'AUTH_OK':
        return this.onAuthOk(data);
      case 'PONG':
        return;
      case 'KICKED':
        return this.onKicked(data);
      case 'MATCH_FOUND':
        return this.onMatchFound(data, msg);
      case 'ROOM_STATE_SNAPSHOT':
        return this.onRoomSnapshot(data, msg);
      case 'ANSWER_ACK':
        return;
      case 'ROOM_SETTLING':
        return this.onRoomSettling(data);
      case 'GAME_OVER':
        return this.onGameOver(data);
      case 'ERROR':
        return this.onError(data);
      default:
        this.log('unhandled frame', type);
    }
  }

  onAuthOk(data) {
    this.sessionGen = data && data.sessionGen ? data.sessionGen : null;
    this.reconnectAttempt = 0;
    this.log('authenticated');
    this.startHeartbeat();
    this.joinQueue();
  }

  onKicked(data) {
    this.log('KICKED:', data && data.reason);
    // Another connection owns this account; do not fight over it.
    this.manualStop = true;
    this.teardownTimers();
    this.closeWs();
  }

  onMatchFound(data, msg) {
    const battleId = String(data.battleId);
    this.stopQueueRefresh();
    this.state = 'in_battle';
    this.readySent = false;
    this.questionPlan = null;
    this.activeBattle = {
      battleId,
      battleType: data.battleType,
      rated: data.rated,
      phase: 'READY',
      surrenderRequested: false,
    };
    this.log('MATCH_FOUND', data.battleType, battleId, 'vs', data.opponentUsername);
    if (data.battleType === 'BOT_PRACTICE') {
      this.log('(race landed in BOT_PRACTICE; will surrender and re-queue)');
    }
  }

  onRoomSnapshot(data, msg) {
    const battleId = String(data.battleId);
    if (!this.activeBattle || this.activeBattle.battleId !== battleId) {
      this.activeBattle = {
        battleId,
        battleType: data.battleType,
        rated: data.rated,
        phase: data.phase,
        surrenderRequested: false,
      };
      this.readySent = false;
      this.questionPlan = null;
    }
    this.activeBattle.phase = data.phase;
    this.activeBattle.battleType = data.battleType;
    this.activeBattle.rated = data.rated;
    this.activeBattle.totalQuestions = data.totalQuestions;

    if (data.battleType === 'BOT_PRACTICE') {
      this.stopQueueRefresh();
      this.state = 'in_battle';
      this.handleBotPractice(data, battleId);
      return;
    }

    this.stopQueueRefresh();
    this.state = 'in_battle';

    if (data.phase === 'READY') {
      if (!this.readySent) {
        this.readySent = true;
        this.send({ type: 'ROOM_READY', battleId });
        this.log('ROOM_READY sent', battleId);
      }
      return;
    }

    if (data.phase === 'PLAYING') {
      this.handlePlaying(data, battleId);
      return;
    }
    // COUNTDOWN / SETTLING / CONFIRMED / ABORTED: wait for GAME_OVER.
  }

  handleBotPractice(data, battleId) {
    if (data.phase === 'READY') {
      // The built-in bot is auto-ready; marking ourselves ready advances the
      // room to COUNTDOWN -> PLAYING where SURRENDER is legal.
      if (!this.readySent) {
        this.readySent = true;
        this.send({ type: 'ROOM_READY', battleId });
      }
      return;
    }
    if (data.phase === 'PLAYING' && !this.activeBattle.surrenderRequested) {
      this.activeBattle.surrenderRequested = true;
      this.send({ type: 'SURRENDER', battleId });
      this.log('SURRENDER sent (BOT_PRACTICE)', battleId);
    }
  }

  handlePlaying(data, battleId) {
    const q = data.currentQuestion;
    if (!q || !q.prompt) return;
    const qi = q.questionIndex != null ? q.questionIndex : (data.self && data.self.currentQuestionIndex);
    if (this.questionPlan && this.questionPlan.qi === qi) return; // already planned
    this.questionPlan = { qi };
    this.planAnswer(battleId, q, qi);
  }

  planAnswer(battleId, q, qi) {
    let correct;
    try {
      correct = solvePrompt(q.prompt, q.answerSpec);
    } catch (e) {
      this.log('SOLVE FAILED for q', qi, ':', q.prompt, '-', e.message);
      this.questionPlan = null;
      return;
    }

    const shouldMiss = Math.random() >= this.accuracy;
    const delay1 = this.humanDelay();
    this.log(
      'plan q', qi, '"' + q.prompt + '"', '=>', correct,
      shouldMiss ? '(miss first)' : ''
    );

    setTimeout(() => {
      const active = this.activeBattle;
      if (!active || active.battleId !== battleId || active.phase !== 'PLAYING') {
        this.questionPlan = null;
        return;
      }
      if (shouldMiss) {
        const wrong = makeWrongAnswer(correct, q.answerSpec);
        this.sendAnswer(battleId, qi, wrong);
        this.log('submit WRONG q', qi, wrong);
        setTimeout(() => {
          const act2 = this.activeBattle;
          if (act2 && act2.battleId === battleId && act2.phase === 'PLAYING') {
            this.sendAnswer(battleId, qi, correct);
            this.log('submit retry correct q', qi, correct);
          }
          this.questionPlan = null;
        }, this.config.wrongRetryDelayMs);
      } else {
        this.sendAnswer(battleId, qi, correct);
        this.log('submit correct q', qi, correct);
        this.questionPlan = null;
      }
    }, delay1);
  }

  sendAnswer(battleId, questionIndex, answer) {
    this.send({
      type: 'SUBMIT_ANSWER',
      battleId,
      data: { questionIndex: Number(questionIndex), answer: String(answer) },
    });
  }

  humanDelay() {
    const base = this.avgDelayMs;
    const spread = base * 0.6;
    const d = base - spread / 2 + Math.random() * spread; // 0.7*base .. 1.3*base
    return Math.max(this.config.minAnswerDelayMs, Math.round(d));
  }

  onRoomSettling(data) {
    this.log('ROOM_SETTLING', data && data.finishReason);
  }

  onGameOver(data) {
    this.log('GAME_OVER', data && data.battleId, data && data.finishReason);
    this.stopQueueRefresh();
    this.state = 'rejoining';
    this.activeBattle = null;
    this.questionPlan = null;
    this.readySent = false;
    setTimeout(() => {
      if (this.manualStop) return;
      this.log('rejoining queue after GAME_OVER');
      this.joinQueue();
    }, this.config.rejoinDelayMs);
  }

  onError(data) {
    const code = Number(data && data.code);
    this.log('WS ERROR', code, data && data.message);
    if (code === 401) {
      // Access token expired -> refresh (or re-login) then reconnect.
      this.reauthAndReconnect();
    } else if (code === 503) {
      // Server incarnation changed -> drop socket and reconnect to resync session.
      this.closeWs();
      this.scheduleReconnect();
    }
  }

  async reauthAndReconnect() {
    try {
      await this.refreshTokens();
    } catch (refreshErr) {
      this.log('refresh failed, re-login:', refreshErr && refreshErr.message);
      try {
        await this.login();
      } catch (loginErr) {
        this.log('login failed:', loginErr && loginErr.message);
      }
    }
    this.closeWs();
    this.connectWs();
  }
}

module.exports = {
  BotAgent,
  QueueRefreshLoop,
  BOT_CONFIGS,
  DEFAULT_CONFIG,
};
