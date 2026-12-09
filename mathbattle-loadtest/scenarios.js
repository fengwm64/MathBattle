'use strict';

/**
 * scenarios.js — end-to-end simulated-user scenarios for the MathBattle
 * load/stress harness. Reuses the production solver verbatim so every
 * submitted answer is byte-for-byte what the server's AnswerJudge accepts.
 */

const { solvePrompt, makeWrongAnswer } = require('../mathbattle-bots/solver.js');
const { VirtualUser, sleep } = require('./client.js');

const AVATAR_RE = /^\/assets\/avatars\/avatar-([1-8])\.png$/;

// ---------------------------------------------------------------------------
// Solver integration helpers
// ---------------------------------------------------------------------------

function solveQuestion(question) {
  const spec = question && question.answerSpec ? question.answerSpec : {};
  const correct = solvePrompt(question.prompt, spec);
  const wrong = makeWrongAnswer(correct, spec);
  return { correct, wrong, format: spec.format || null };
}

function parseAvatarIndex(url) {
  const m = typeof url === 'string' ? url.match(AVATAR_RE) : null;
  return m ? Number(m[1]) : null;
}

function uniqueName(vu) {
  const suffix = String(vu.runId).replace(/[^A-Za-z0-9]/g, '').slice(-4) || '0000';
  return `压测${String(vu.id).padStart(2, '0')}_${suffix}`.slice(0, 20);
}

function hostFrom(vu) {
  try {
    return new URL(vu.baseUrl).hostname;
  } catch (e) {
    return '127.0.0.1';
  }
}

// ---------------------------------------------------------------------------
// Scenario 1 — User identity & profile lifecycle (pure REST)
// ---------------------------------------------------------------------------

async function identityLifecycle(vu) {
  const checks = [];
  const ck = (name, pass, detail) => checks.push({ name, pass: !!pass, detail: detail || '' });

  const login = await vu.mockLogin('');
  ck('mock-login ok', login.ok, `code=${login.code}`);
  const user = login.json && login.json.data && login.json.data.user;
  ck('returns user object', !!user, user && user.userId);
  ck('server assigns natural nickname', !!user && typeof user.username === 'string' && user.username.length >= 2, user && user.username);
  const idx0 = parseAvatarIndex(user && user.avatarUrl);
  ck('avatar is preset path', idx0 !== null, user && user.avatarUrl);

  if (login.ok && login.json.data) {
    vu.tokens = { accessToken: login.json.data.accessToken, refreshToken: login.json.data.refreshToken };
    vu.userId = user && user.userId;
    vu.profile = user;
  }

  if (vu.tokens.refreshToken) {
    const ref = await vu.refresh();
    ck('refresh ok', ref.ok, `code=${ref.code}`);
    if (ref.ok && ref.json.data) {
      vu.tokens = { accessToken: ref.json.data.accessToken, refreshToken: ref.json.data.refreshToken };
    }
  } else {
    ck('refresh ok', false, 'no refresh token to test');
  }

  const prof = await vu.getProfile();
  ck('get profile ok', prof.ok && !!prof.json.data, prof.ok ? prof.json.data.username : `code=${prof.code}`);

  const newName = uniqueName(vu);
  const newAvatarKey = 'preset:avatar-' + (idx0 === null ? 2 : (idx0 % 8) + 1);
  const upd = await vu.updateProfile({ username: newName, avatarKey: newAvatarKey });
  ck('update profile ok', upd.ok, `code=${upd.code}`);
  const updData = upd.json && upd.json.data;
  ck('username changed', upd.ok && updData && updData.username === newName, updData && updData.username);
  const idx1 = parseAvatarIndex(updData && updData.avatarUrl);
  ck('avatar updated to preset path', idx1 !== null && idx1 !== idx0, updData && updData.avatarUrl);

  const stats = await vu.getStats();
  ck('stats ok', stats.ok && stats.json.data && typeof stats.json.data.rating === 'number', stats.ok ? `rating=${stats.json.data.rating}` : `code=${stats.code}`);

  const cats = await vu.getCategories();
  ck('categories ok', cats.ok && !!cats.json.data);
  const tiers = cats.json && cats.json.data && cats.json.data.tiers;
  const playlists = cats.json && cats.json.data && cats.json.data.rankedPlaylists;
  ck('catalog has 8 tiers', Array.isArray(tiers) && tiers.length === 8, tiers && tiers.length);
  ck('catalog has 5 ranked playlists', Array.isArray(playlists) && playlists.length === 5, playlists && playlists.length);

  const lb = await vu.getLeaderboard();
  ck('leaderboard ok', lb.ok && lb.json.data && Array.isArray(lb.json.data.entries), lb.ok ? `entries=${lb.json.data.entries.length}` : `code=${lb.code}`);

  const mdl = await vu.getModelLatest();
  ck('model latest ok', mdl.ok && mdl.json.data && typeof mdl.json.data.sha256 === 'string' && mdl.json.data.sha256.length === 64, mdl.ok ? mdl.json.data.version : `code=${mdl.code}`);

  const ok = checks.every((c) => c.pass);
  return { name: 'identity', ok, error: null, checks, userId: vu.userId };
}

// ---------------------------------------------------------------------------
// Scenario 2 — Practice & errorbook E2E loop
// ---------------------------------------------------------------------------

async function practiceErrorbookLoop(vu, opts = {}) {
  const checks = [];
  const ck = (name, pass, detail) => checks.push({ name, pass: !!pass, detail: detail || '' });
  const modeId = opts.modeId || 3;
  const count = opts.count || 3;

  const start = await vu.startPractice(modeId, count);
  const questions = start.json && start.json.data && start.json.data.questions;
  ck('practice start ok', start.ok && Array.isArray(questions) && questions.length === count, start.ok ? `count=${questions && questions.length}` : `code=${start.code}`);
  if (!start.ok || !Array.isArray(questions) || questions.length === 0) {
    return { name: 'practice', ok: false, error: 'practice start failed', checks, modeId };
  }
  const sessionId = start.json.data.sessionId;
  const target = questions[0];
  const sol = solveQuestion(target);

  const w1 = await vu.practiceAnswer(sessionId, target.questionIndex, sol.wrong);
  ck('wrong answer judged incorrect', w1.ok && w1.json.data && w1.json.data.correct === false, w1.ok ? `reason=${w1.json.data.reason}` : `code=${w1.code}`);

  const c1 = await vu.practiceAnswer(sessionId, target.questionIndex, sol.correct);
  ck('correct retry judged correct', c1.ok && c1.json.data && c1.json.data.correct === true, c1.ok ? `reason=${c1.json.data.reason}` : `code=${c1.code}`);

  const answers = questions.map((q) => {
    const s = solveQuestion(q);
    return {
      questionIndex: q.questionIndex,
      answer: q.questionIndex === target.questionIndex ? s.wrong : s.correct,
      responseTimeMs: 900,
    };
  });
  const check = await vu.practiceCheck(sessionId, answers);
  ck('practice check ok', check.ok && check.json.data && check.json.data.totalQuestions === count, check.ok ? `accuracy=${check.json.data.accuracyPercent}` : `code=${check.code}`);

  const stats1 = await vu.getErrorbookStats();
  const total1 = stats1.ok && stats1.json.data ? stats1.json.data.totalErrors : -1;
  ck('errorbook contains wrong question', total1 >= 1, `totalErrors=${total1}`);

  const list = await vu.getErrorbookList(modeId, 1, 50);
  const items = list.json && list.json.data && list.json.data.items;
  const item = Array.isArray(items)
    ? items.find((it) => it.pedagogicalFingerprint === target.pedagogicalFingerprint || it.questionContent === target.prompt)
    : null;
  ck('errorbook list contains target', !!item, item ? item.pedagogicalFingerprint : 'not found');

  let deleted = false;
  let total2 = total1;
  if (item) {
    const del = await vu.deleteErrorbook(item.pedagogicalFingerprint);
    deleted = del.ok;
    ck('delete ok', del.ok, `code=${del.code}`);
    const stats2 = await vu.getErrorbookStats();
    total2 = stats2.ok && stats2.json.data ? stats2.json.data.totalErrors : total1;
    ck('errorbook count decremented', total2 < total1, `${total1} -> ${total2}`);
  } else {
    ck('delete ok', false, 'no item to delete');
    ck('errorbook count decremented', false, 'no item to delete');
  }

  const ok = checks.every((c) => c.pass);
  return { name: 'practice', ok, error: null, checks, modeId, totalBefore: total1, totalAfter: total2, deleted };
}

// ---------------------------------------------------------------------------
// Core PvP battle engine (WS)
// ---------------------------------------------------------------------------

function answerDelayFn() {
  return Math.round(600 + Math.random() * 900); // 600..1500ms, safely under 5 fps
}

/**
 * Drive a single ranked battle over WebSocket to terminal state.
 *
 * opts: playlistId, ticketId, missRate, answerDelayMs,
 *   surrenderOnPlaying, dropAfterAnswered, idempotencyProbe, wrongIndexProbe
 */
async function playBattle(vu, opts = {}) {
  const playlistId = opts.playlistId || 1;
  const missRate = opts.missRate !== undefined ? opts.missRate : 0.3;
  const answerDelayMs = opts.answerDelayMs || answerDelayFn;
  let ticketId = opts.ticketId;

  const res = {
    name: 'pvp', playlistId, ticketId: null,
    battleId: null, battleType: null, phase: null,
    finished: false, surrendered: false, aborted: false, reconnected: false,
    answered: 0, wrongSent: 0, retries: 0,
    result: null, error: null, checks: [],
  };
  const ck = (name, pass, detail) => res.checks.push({ name, pass: !!pass, detail: detail || '' });

  const planned = new Set();
  const delay = () => (typeof answerDelayMs === 'function' ? answerDelayMs() : answerDelayMs);

  try {
    vu.clearInbox();

    // Robust join: retry with a fresh ticket when the server rejects the join
    // because the previous battle's settlement is still draining (409).
    let first = null;
    for (let attempt = 0; attempt < 4; attempt++) {
      if (attempt > 0) await sleep(1500);
      ticketId = opts.ticketId || vu.genId('tkt');
      res.ticketId = ticketId;
      await vu.send('MATCH_JOIN', { playlistId: Number(playlistId), ticketId });
      first = await vu.waitFor(
        (m) => m.type === 'MATCH_FOUND' || m.type === 'ROOM_STATE_SNAPSHOT' || m.type === 'ERROR',
        20000
      );
      if (first.type === 'ERROR') {
        const code = Number(first.data && first.data.code);
        if (code === 409) {
          ck('MATCH_JOIN retried after 409', true, `${first.data && first.data.message}`);
          continue;
        }
        res.error = first.data;
        res.aborted = true;
        ck('no server ERROR', false, `${first.data && first.data.code}: ${first.data && first.data.message}`);
        return res;
      }
      break;
    }
    if (!first || first.type === 'ERROR') {
      res.aborted = true;
      ck('battle matched', false, first && first.data ? String(first.data.code) : 'no frame');
      return res;
    }

    if (first.type === 'MATCH_FOUND') {
      res.battleId = String(first.data && first.data.battleId);
      res.battleType = first.data && first.data.battleType;
      ck('MATCH_FOUND received', !!res.battleId, `${res.battleType} vs ${first.data && first.data.opponentUsername}`);
    } else {
      res.battleId = String(first.data && first.data.battleId);
      res.battleType = first.data && first.data.battleType;
    }

    let readySent = false;
    let dropped = false;
    let wrongIndexDone = !opts.wrongIndexProbe;
    let idemDone = !opts.idempotencyProbe;

    while (true) {
      const msg = await vu.waitFor(
        (m) =>
          m.type === 'ROOM_STATE_SNAPSHOT' ||
          m.type === 'ROOM_SETTLING' ||
          m.type === 'GAME_OVER' ||
          m.type === 'ERROR' ||
          m.type === 'KICKED',
        90000
      );

      if (msg.type === 'ERROR') {
        res.error = msg.data;
        res.aborted = true;
        ck('no server ERROR', false, `${msg.data && msg.data.code}: ${msg.data && msg.data.message}`);
        break;
      }
      if (msg.type === 'KICKED') {
        res.error = msg.data;
        res.aborted = true;
        ck('no KICKED', false, msg.data && msg.data.reason);
        break;
      }
      if (msg.type === 'GAME_OVER') {
        res.result = msg.data;
        res.finished = true;
        ck('GAME_OVER received', true, msg.data && msg.data.finishReason);
        break;
      }
      if (msg.type === 'ROOM_SETTLING') {
        res.phase = 'SETTLING';
        continue;
      }

      const snap = msg.data || {};
      if (snap.battleId !== undefined && String(snap.battleId) !== res.battleId) continue;
      res.battleId = String(snap.battleId || res.battleId);
      res.battleType = snap.battleType || res.battleType;
      res.phase = snap.phase;

      if (snap.phase === 'READY') {
        if (!readySent) {
          readySent = true;
          await vu.send('ROOM_READY', undefined, { battleId: res.battleId });
        }
        continue;
      }
      if (snap.phase === 'COUNTDOWN') continue;
      if (snap.phase !== 'PLAYING') continue;

      if (!dropped && opts.dropAfterAnswered > 0 && res.answered >= opts.dropAfterAnswered) {
        dropped = true;
        await doReconnect(vu, ticketId, res, ck);
      }

      const q = snap.currentQuestion;
      if (!q || !q.prompt) continue;
      const qi = q.questionIndex != null ? q.questionIndex : (snap.self && snap.self.currentQuestionIndex);
      if (qi === undefined || qi === null) continue;
      if (planned.has(qi)) continue;
      planned.add(qi);

      if (opts.surrenderOnPlaying) {
        await vu.send('SURRENDER', undefined, { battleId: res.battleId });
        res.surrendered = true;
        continue;
      }

      const sol = solveQuestion(q);

      if (!wrongIndexDone) {
        wrongIndexDone = true;
        const bogus = await vu.send('SUBMIT_ANSWER', { questionIndex: 9999, answer: String(sol.correct) }, { battleId: res.battleId });
        const ackOrErr = await vu.waitFor(
          (m) => (m.type === 'ANSWER_ACK' && m.actionId === bogus) || m.type === 'ERROR',
          8000
        );
        const graceful = ackOrErr.type === 'ERROR'
          ? true
          : ackOrErr.data && ackOrErr.data.accepted === false;
        ck('wrong questionIndex rejected gracefully', graceful,
          ackOrErr.type === 'ERROR'
            ? `ERROR ${ackOrErr.data && ackOrErr.data.code}`
            : `ack accepted=${ackOrErr.data && ackOrErr.data.accepted} reason=${ackOrErr.data && ackOrErr.data.reason}`);
      }

      if (!idemDone) {
        idemDone = true;
        const actionId = vu.genId('act');
        const payload = { questionIndex: Number(qi), answer: String(sol.correct) };
        await vu.send('SUBMIT_ANSWER', payload, { battleId: res.battleId, actionId });
        await vu.send('SUBMIT_ANSWER', payload, { battleId: res.battleId, actionId });
        res.answered += 2;
        const ack1 = await vu.waitFor((m) => m.type === 'ANSWER_ACK' && m.actionId === actionId, 8000);
        const ack2 = await vu.waitFor((m) => m.type === 'ANSWER_ACK' && m.actionId === actionId, 8000);
        const sameScore = ack1.data && ack2.data && ack1.data.newScore === ack2.data.newScore;
        ck('idempotent ANSWER_ACK without double score', sameScore, `score=${ack1.data && ack1.data.newScore} (twice)`);
        continue;
      }

      await sleep(delay());

      const shouldMiss = Math.random() < missRate;
      if (shouldMiss) {
        await vu.send('SUBMIT_ANSWER', { questionIndex: Number(qi), answer: String(sol.wrong) }, { battleId: res.battleId });
        res.answered += 1;
        res.wrongSent += 1;
        await sleep(600 + Math.random() * 500);
        await vu.send('SUBMIT_ANSWER', { questionIndex: Number(qi), answer: String(sol.correct) }, { battleId: res.battleId });
        res.answered += 1;
        res.retries += 1;
      } else {
        await vu.send('SUBMIT_ANSWER', { questionIndex: Number(qi), answer: String(sol.correct) }, { battleId: res.battleId });
        res.answered += 1;
      }
    }

    // Surrender: verify no stuck room remains after settlement.
    if (opts.surrenderOnPlaying && res.finished) {
      const act = await vu.getActiveBattle(ticketId);
      const st = act.json && act.json.data && act.json.data.state;
      ck('surrender leaves no stuck room', st === 'CONFIRMED', `state=${st}`);
    }
  } catch (e) {
    res.aborted = true;
    res.error = e && e.message;
    ck('battle completed', false, e && e.message);
  }

  res.ok = res.finished && !res.aborted;
  return res;
}

async function doReconnect(vu, ticketId, res, ck) {
  vu.closeWs();
  await sleep(700 + Math.random() * 500);

  await vu.openWs();
  await vu.send('AUTH', { token: vu.tokens.accessToken, capabilities: vu.capabilities });
  await vu.waitFor((m) => m.type === 'AUTH_OK', 8000);
  vu.clearInbox();

  await vu.send('SYNC_REQ', { ticketId });
  const act = await vu.getActiveBattle(ticketId);
  const st = act.json && act.json.data && act.json.data.state;
  ck('reconnect recovers via battle/active', !!st && (st === 'ACTIVE_ROOM' || st === 'CONFIRMED' || st === 'SETTLING'), `state=${st}`);
  res.reconnected = true;
}

// ---------------------------------------------------------------------------
// Scenario 3 — ranked PvP battle (single)
// ---------------------------------------------------------------------------

async function pvpBattle(vu, opts = {}) {
  return playBattle(vu, opts);
}

// ---------------------------------------------------------------------------
// Scenario 4 — chaos & resilience probes (each on an isolated fresh VU)
// ---------------------------------------------------------------------------

async function bootFreshVu(baseVu, tag) {
  const vu = new VirtualUser({
    id: `${baseVu.id}-${tag}-${Math.floor(Math.random() * 1e6)}`,
    runId: baseVu.runId,
    host: hostFrom(baseVu),
  });
  const login = await vu.mockLogin('');
  if (!login.ok) throw new Error(`boot mock-login failed: ${login.code}`);
  vu.tokens = { accessToken: login.json.data.accessToken, refreshToken: login.json.data.refreshToken };
  vu.userId = login.json.data.user && login.json.data.user.userId;
  await vu.wsLogin();
  return vu;
}

async function cancelProbe(vu, playlistId) {
  const res = {
    name: 'pvp-cancel', playlistId, ticketId: vu.genId('tkt'),
    finished: false, surrendered: false, aborted: false, reconnected: false,
    answered: 0, wrongSent: 0, retries: 0, cancelClean: null,
    result: null, error: null, checks: [],
  };
  const ck = (name, pass, detail) => res.checks.push({ name, pass: !!pass, detail: detail || '' });

  try {
    await vu.send('MATCH_JOIN', { playlistId: Number(playlistId), ticketId: res.ticketId });
    await sleep(120); // cancel well inside the 500ms matcher poll window
    await vu.send('MATCH_CANCEL', { ticketId: res.ticketId });

    let st = null;
    for (let i = 0; i < 12; i++) {
      const a = await vu.getActiveBattle(res.ticketId);
      st = a.json && a.json.data && a.json.data.state;
      if (st === 'NOT_FOUND' || st === 'CONFIRMED') break;
      await sleep(250);
    }
    res.cancelClean = st === 'NOT_FOUND';
    ck('queue cancel results in NOT_FOUND', st === 'NOT_FOUND', `state=${st}`);

    // Rare: matched before cancel landed. Drain the battle to terminal so no
    // room is left stuck (isolated VU; the ready-timeout will settle it).
    if (st === 'ACTIVE_ROOM' || st === 'MATCHING' || st === 'SETTLING' || st === 'RECOVERING') {
      try {
        await vu.waitFor((m) => m.type === 'GAME_OVER' || m.type === 'ROOM_SETTLING', 30000);
      } catch (e) { /* ignore */ }
      const a2 = await vu.getActiveBattle(res.ticketId);
      const st2 = a2.json && a2.json.data && a2.json.data.state;
      ck('cancel-drained battle terminal', st2 === 'CONFIRMED' || st2 === 'NOT_FOUND', `state=${st2}`);
    }
    res.finished = true;
  } catch (e) {
    res.aborted = true;
    res.error = e && e.message;
    ck('queue cancel', false, e && e.message);
  }
  res.ok = res.cancelClean === true;
  return res;
}

async function chaosProbes(vu, opts = {}) {
  const playlistId = opts.playlistId || 1;
  const results = [];

  // 4a. queue cancel
  {
    let v;
    try {
      v = await bootFreshVu(vu, 'cancel');
      results.push(await cancelProbe(v, playlistId));
    } catch (e) {
      results.push({ name: 'pvp-cancel', ok: false, error: e.message, checks: [{ name: 'boot', pass: false, detail: e.message }] });
    } finally {
      if (v) await v.teardown().catch(() => {});
    }
  }

  // 4b. surrender mid-game
  {
    let v;
    try {
      v = await bootFreshVu(vu, 'surr');
      results.push(await playBattle(v, { playlistId, surrenderOnPlaying: true }));
    } catch (e) {
      results.push({ name: 'pvp-surrender', ok: false, error: e.message, checks: [{ name: 'boot', pass: false, detail: e.message }] });
    } finally {
      if (v) await v.teardown().catch(() => {});
    }
  }

  // 4c. mid-battle reconnect
  {
    let v;
    try {
      v = await bootFreshVu(vu, 'recon');
      results.push(await playBattle(v, { playlistId, dropAfterAnswered: 2, missRate: 0 }));
    } catch (e) {
      results.push({ name: 'pvp-reconnect', ok: false, error: e.message, checks: [{ name: 'boot', pass: false, detail: e.message }] });
    } finally {
      if (v) await v.teardown().catch(() => {});
    }
  }

  // 4d. idempotency + wrong-index anti-cheat
  {
    let v;
    try {
      v = await bootFreshVu(vu, 'idem');
      results.push(await playBattle(v, { playlistId, idempotencyProbe: true, wrongIndexProbe: true, missRate: 0 }));
    } catch (e) {
      results.push({ name: 'pvp-idem', ok: false, error: e.message, checks: [{ name: 'boot', pass: false, detail: e.message }] });
    } finally {
      if (v) await v.teardown().catch(() => {});
    }
  }

  const checks = results.flatMap((r) => r.checks || []);
  const ok = checks.every((c) => c.pass);
  return { name: 'chaos', ok, error: null, checks, probes: results };
}

module.exports = {
  solveQuestion,
  parseAvatarIndex,
  uniqueName,
  hostFrom,
  identityLifecycle,
  practiceErrorbookLoop,
  playBattle,
  pvpBattle,
  chaosProbes,
  cancelProbe,
  bootFreshVu,
  AVATAR_RE,
};
