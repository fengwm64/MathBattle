'use strict';

/**
 * runner.js — CLI orchestrator for the MathBattle E2E simulated-user
 * stress & load test suite.
 *
 * Usage:
 *   node runner.js --users 6 --rounds 1 --host 192.168.211.223 --chaos
 *
 * Writes structured JSON + Markdown reports into ./reports/.
 */

const fs = require('fs');
const path = require('path');
const os = require('os');
const { randomUUID } = require('crypto');
const { VirtualUser, LatencyStats, sleep } = require('./client.js');
const {
  identityLifecycle,
  practiceErrorbookLoop,
  pvpBattle,
  chaosProbes,
} = require('./scenarios.js');

const REPORTS_DIR = path.join(__dirname, 'reports');

function parseArgs(argv) {
  const args = {
    users: 6,
    rounds: 1,
    host: '192.168.211.223',
    concurrency: null,
    chaos: false,
    stage: null,
    timeoutMs: 90000,
  };
  for (let i = 0; i < argv.length; i++) {
    const a = argv[i];
    const next = () => argv[++i];
    if (a === '--users') args.users = parseInt(next(), 10);
    else if (a === '--rounds') args.rounds = parseInt(next(), 10);
    else if (a === '--host') args.host = String(next());
    else if (a === '--concurrency') args.concurrency = parseInt(next(), 10);
    else if (a === '--chaos') args.chaos = true;
    else if (a === '--stage') args.stage = String(next());
    else if (a === '--timeout') args.timeoutMs = parseInt(next(), 10);
    else if (a === '--help' || a === '-h') {
      console.log(helpText());
      process.exit(0);
    }
  }
  if (args.stage === 'smoke') {
    args.users = args.users || 6;
    args.rounds = 1;
    args.chaos = true;
  } else if (args.stage === 'stress') {
    args.users = args.users || 30;
    args.chaos = true;
  }
  if (!args.concurrency) args.concurrency = args.users;
  return args;
}

function helpText() {
  return [
    'MathBattle load/stress runner',
    '',
    'Options:',
    '  --users N          virtual users (default 6)',
    '  --rounds N         workload rounds per VU (default 1)',
    '  --host H           target host (default 192.168.211.223)',
    '  --concurrency N    max concurrent VUs (default = users)',
    '  --chaos            include chaos & resilience probes',
    '  --stage smoke|stress  preset (smoke=6 users, stress=30 users)',
    '  --timeout MS       per-VU workload timeout (default 90000)',
  ].join('\n');
}

// ---------------------------------------------------------------------------
// Aggregation
// ---------------------------------------------------------------------------

function makeRun(args) {
  return {
    runId: randomUUID().slice(0, 8),
    startedAt: new Date().toISOString(),
    host: args.host,
    args,
    totalVUs: 0,
    rounds: 0,
    identity: { ok: 0, fail: 0, checks: [] },
    practice: { ok: 0, fail: 0, checks: [], deleted: 0 },
    battles: {
      total: 0, finished: 0, surrendered: 0, aborted: 0,
      reconnected: 0, answered: 0, wrongSent: 0, retries: 0,
      byType: {}, checks: [],
    },
    chaos: { ok: 0, fail: 0, checks: [], ran: 0 },
    restRequests: 0, restFailures: 0,
    wsSent: 0, wsReceived: 0, wsErrors: 0,
    latency: new Map(), // op -> LatencyStats (aggregate)
    invariantViolations: [],
    errorTaxonomy: {},
    healthBefore: null,
    healthAfter: null,
    postStormBattle: null,
  };
}

function recordChecks(section, checks) {
  for (const c of checks || []) {
    section.checks.push(c);
  }
}

function mergeVuMetrics(run, vu) {
  run.restRequests += vu.restRequests;
  run.restFailures += vu.restFailures;
  run.wsSent += vu.wsSent;
  run.wsReceived += vu.wsReceived;
  run.wsErrors += vu.wsErrors;
  for (const v of vu.invariantViolations || []) {
    run.invariantViolations.push(v);
  }
  for (const [op, stats] of vu.restStats.entries()) {
    if (!run.latency.has(op)) run.latency.set(op, new LatencyStats());
    const agg = run.latency.get(op);
    for (const s of stats.samples) agg.record(s);
  }
  for (const [key, n] of Object.entries(vu.errorTaxonomy())) {
    run.errorTaxonomy[key] = (run.errorTaxonomy[key] || 0) + n;
  }
}

// ---------------------------------------------------------------------------
// Workload
// ---------------------------------------------------------------------------

function playlistFor(vu, round) {
  return (((vu.id + round) % 4) + 1); // round-robin across playlists 1..4
}

async function runWorkload(vu, round, run) {
  const playlist = playlistFor(vu, round);

  if (round === 0) {
    const idRes = await identityLifecycle(vu);
    run.identity[idRes.ok ? 'ok' : 'fail'] += 1;
    recordChecks(run.identity, idRes.checks);
  }

  // Practice + errorbook loop.
  const pracRes = await practiceErrorbookLoop(vu, { modeId: (round % 3) + 1 });
  run.practice[pracRes.ok ? 'ok' : 'fail'] += 1;
  if (pracRes.deleted) run.practice.deleted += 1;
  recordChecks(run.practice, pracRes.checks);

  // Mixed read traffic.
  await vu.getLeaderboard().catch(() => {});
  await vu.getCategories().catch(() => {});
  await vu.getStats().catch(() => {});

  // Establish (or reuse) the WebSocket session before the battle.
  if (!vu.wsOpen) {
    await vu.wsLogin();
  }
  // Keep the connection alive (server reader-idle is 45s).
  vu.startHeartbeat(10000);

  // Ranked PvP battle.
  const battle = await pvpBattle(vu, { playlistId: playlist });
  run.battles.total += 1;
  if (battle.finished) run.battles.finished += 1;
  if (battle.surrendered) run.battles.surrendered += 1;
  if (battle.aborted) run.battles.aborted += 1;
  if (battle.reconnected) run.battles.reconnected += 1;
  run.battles.answered += battle.answered;
  run.battles.wrongSent += battle.wrongSent;
  run.battles.retries += battle.retries;
  if (battle.battleType) {
    run.battles.byType[battle.battleType] = (run.battles.byType[battle.battleType] || 0) + 1;
  }
  recordChecks(run.battles, battle.checks);

  // Chaos probes: run only on a small subset of VUs, only in round 0.
  if (run.args.chaos && round === 0 && vu.id < Math.max(1, Math.min(3, run.args.users))) {
    const chaos = await chaosProbes(vu, { playlistId: playlist });
    run.chaos.ran += 1;
    run.chaos[chaos.ok ? 'ok' : 'fail'] += 1;
    recordChecks(run.chaos, chaos.checks);
  }

  return vu;
}

// ---------------------------------------------------------------------------
// Concurrency helper
// ---------------------------------------------------------------------------

async function runWithConcurrency(items, limit, fn) {
  const queue = items.slice();
  const workers = [];
  const workerCount = Math.max(1, Math.min(limit, queue.length));
  for (let w = 0; w < workerCount; w++) {
    workers.push((async () => {
      while (queue.length) {
        const item = queue.shift();
        await fn(item);
      }
    })());
  }
  await Promise.all(workers);
}

// ---------------------------------------------------------------------------
// Reports
// ---------------------------------------------------------------------------

function latencyTable(run) {
  const rows = [];
  for (const [op, stats] of run.latency.entries()) {
    rows.push({
      op,
      count: stats.count,
      min: stats.min === null ? null : Math.round(stats.min * 100) / 100,
      avg: stats.avg === null ? null : Math.round(stats.avg * 100) / 100,
      p50: stats.p50 === null ? null : Math.round(stats.p50 * 100) / 100,
      p95: stats.p95 === null ? null : Math.round(stats.p95 * 100) / 100,
      p99: stats.p99 === null ? null : Math.round(stats.p99 * 100) / 100,
      max: stats.max === null ? null : Math.round(stats.max * 100) / 100,
    });
  }
  rows.sort((a, b) => a.op.localeCompare(b.op));
  return rows;
}

function writeReports(run) {
  if (!fs.existsSync(REPORTS_DIR)) fs.mkdirSync(REPORTS_DIR, { recursive: true });
  const base = path.join(REPORTS_DIR, `report-${run.runId}`);

  const json = {
    runId: run.runId,
    startedAt: run.startedAt,
    finishedAt: new Date().toISOString(),
    host: run.host,
    args: run.args,
    summary: {
      totalVUs: run.totalVUs,
      rounds: run.rounds,
      identity: run.identity.ok + '/' + (run.identity.ok + run.identity.fail),
      practice: run.practice.ok + '/' + (run.practice.ok + run.practice.fail),
      battles: run.battles,
      chaos: { ran: run.chaos.ran, ok: run.chaos.ok, fail: run.chaos.fail },
      restRequests: run.restRequests,
      restFailures: run.restFailures,
      wsSent: run.wsSent,
      wsReceived: run.wsReceived,
      wsErrors: run.wsErrors,
    },
    latency: latencyTable(run),
    invariantViolations: run.invariantViolations,
    errorTaxonomy: run.errorTaxonomy,
    healthBefore: run.healthBefore,
    healthAfter: run.healthAfter,
    postStormBattle: run.postStormBattle,
    failedChecks: {
      identity: run.identity.checks.filter((c) => !c.pass),
      practice: run.practice.checks.filter((c) => !c.pass),
      battles: run.battles.checks.filter((c) => !c.pass),
      chaos: run.chaos.checks.filter((c) => !c.pass),
    },
  };

  fs.writeFileSync(base + '.json', JSON.stringify(json, null, 2));
  fs.writeFileSync(base + '.md', renderMarkdown(run, json));
  return base;
}

function renderMarkdown(run, json) {
  const L = [];
  const push = (s = '') => L.push(s);

  push('# MathBattle Load / Stress Test Report');
  push();
  push(`- **Run** \`${run.runId}\` — ${run.startedAt} → ${json.finishedAt}`);
  push(`- **Host** \`${run.host}\` (HTTP :8080, WS :8081/ws)`);
  push(`- **VUs** ${run.totalVUs} · **rounds** ${run.rounds} · **concurrency** ${run.args.concurrency} · **chaos** ${run.args.chaos}`);
  push();

  push('## Summary');
  push();
  const b = run.battles;
  push(`| Metric | Value |`);
  push(`| --- | --- |`);
  push(`| Identity lifecycle | ${run.identity.ok}/${run.identity.ok + run.identity.fail} passed |`);
  push(`| Practice & errorbook | ${run.practice.ok}/${run.practice.ok + run.practice.fail} passed |`);
  push(`| Battles total / finished / surrendered / aborted | ${b.total} / ${b.finished} / ${b.surrendered} / ${b.aborted} |`);
  push(`| Answers sent / wrong / retries | ${b.answered} / ${b.wrongSent} / ${b.retries} |`);
  push(`| Chaos probes | ${run.chaos.ran} ran, ${run.chaos.ok} ok / ${run.chaos.fail} fail |`);
  push(`| REST requests / failures | ${run.restRequests} / ${run.restFailures} |`);
  push(`| WS sent / received / errors | ${run.wsSent} / ${run.wsReceived} / ${run.wsErrors} |`);
  push(`| AI-leak invariant violations | ${run.invariantViolations.length} |`);
  push();

  push('## REST latency (ms)');
  push();
  push('| op | count | min | avg | p50 | p95 | p99 | max |');
  push('| --- | --- | --- | --- | --- | --- | --- | --- |');
  for (const r of json.latency) {
    push(`| ${r.op} | ${r.count} | ${fmt(r.min)} | ${fmt(r.avg)} | ${fmt(r.p50)} | ${fmt(r.p95)} | ${fmt(r.p99)} | ${fmt(r.max)} |`);
  }
  push();

  if (Object.keys(run.errorTaxonomy).length) {
    push('## Error taxonomy');
    push();
    push('| category | count |');
    push('| --- | --- |');
    for (const [k, v] of Object.entries(run.errorTaxonomy)) push(`| ${k} | ${v} |`);
    push();
  }

  push('## Health');
  push();
  push(`- Before: \`${JSON.stringify(run.healthBefore)}\``);
  push(`- After:  \`${JSON.stringify(run.healthAfter)}\``);
  if (run.postStormBattle) push(`- Post-storm fresh battle: \`${JSON.stringify(run.postStormBattle)}\``);
  push();

  const failed = [
    ['Identity', run.identity.checks],
    ['Practice', run.practice.checks],
    ['Battle', run.battles.checks],
    ['Chaos', run.chaos.checks],
  ];
  const anyFail = failed.some(([, c]) => c.some((x) => !x.pass));
  if (anyFail) {
    push('## Failed checks');
    push();
    for (const [label, checks] of failed) {
      for (const c of checks.filter((x) => !x.pass)) {
        push(`- **${label}** \`${c.name}\` — ${c.detail || ''}`);
      }
    }
    push();
  }

  if (run.invariantViolations.length) {
    push('## AI-leak invariant violations');
    push();
    for (const v of run.invariantViolations) {
      push(`- \`${v.source}\`: ${v.patterns.join(', ')}`);
    }
    push();
  }

  return L.join('\n') + '\n';
}

function fmt(v) {
  return v === null || v === undefined ? '—' : String(v);
}

// ---------------------------------------------------------------------------
// Main
// ---------------------------------------------------------------------------

async function main() {
  const args = parseArgs(process.argv.slice(2));
  const run = makeRun(args);
  console.log(`[runner] run=${run.runId} host=${args.host} users=${args.users} rounds=${args.rounds} concurrency=${args.concurrency} chaos=${args.chaos}`);

  // Pre-flight health.
  const preVu = new VirtualUser({ id: 'pre', runId: run.runId, host: args.host });
  try {
    const h = await preVu.getHealth();
    run.healthBefore = h.json;
    console.log(`[runner] health before: ${JSON.stringify(h.json)}`);
  } catch (e) {
    run.healthBefore = { status: 'UNREACHABLE', error: e.message };
    console.log(`[runner] health before: UNREACHABLE (${e.message})`);
  }

  const vus = [];
  for (let i = 0; i < args.users; i++) {
    vus.push(new VirtualUser({ id: i, runId: run.runId, host: args.host }));
  }
  run.totalVUs = vus.length;

  run.rounds = args.rounds;

  const t0 = Date.now();
  let done = 0;

  // Each virtual user keeps one persistent WebSocket connection across its
  // rounds (a realistic simulated user), then tears down exactly once.
  await runWithConcurrency(vus, args.concurrency, async (vu) => {
    for (let round = 0; round < args.rounds; round++) {
      try {
        await Promise.race([
          runWorkload(vu, round, run),
          sleep(args.timeoutMs).then(() => {
            throw new Error(`vu:${vu.id} round:${round} timeout ${args.timeoutMs}ms`);
          }),
        ]);
      } catch (e) {
        run.errorTaxonomy['round:error'] = (run.errorTaxonomy['round:error'] || 0) + 1;
        console.log(`[runner] vu:${vu.id} round:${round} error: ${e.message}`);
        // Reset the connection so the next round starts clean.
        await vu.closeWs();
      }
    }
    mergeVuMetrics(run, vu);
    await vu.teardown().catch(() => {});
    done += 1;
    if (done % Math.max(1, Math.floor(args.users / 10)) === 0 || done === args.users) {
      console.log(`[runner] progress ${done}/${args.users} VUs (${((Date.now() - t0) / 1000).toFixed(1)}s)`);
    }
  });

  // Post-storm health + fresh-VU battle.
  const postVu = new VirtualUser({ id: 'post', runId: run.runId, host: args.host });
  try {
    const h = await postVu.getHealth();
    run.healthAfter = h.json;
    console.log(`[runner] health after: ${JSON.stringify(h.json)}`);
  } catch (e) {
    run.healthAfter = { status: 'UNREACHABLE', error: e.message };
  }

  // Fresh VU full battle to prove the server is still healthy post-storm.
  try {
    const fresh = new VirtualUser({ id: 'fresh', runId: run.runId, host: args.host });
    const login = await fresh.mockLogin('');
    fresh.tokens = {
      accessToken: login.json.data.accessToken,
      refreshToken: login.json.data.refreshToken,
    };
    fresh.userId = login.json.data.user.userId;
    await fresh.wsLogin();
    const battle = await pvpBattle(fresh, { playlistId: 1 });
    run.postStormBattle = {
      finished: battle.finished,
      aborted: battle.aborted,
      battleType: battle.battleType,
      result: battle.result,
      error: battle.error,
    };
    console.log(`[runner] post-storm fresh battle: finished=${battle.finished} type=${battle.battleType}`);
    await fresh.teardown().catch(() => {});
  } catch (e) {
    run.postStormBattle = { finished: false, error: e.message };
    console.log(`[runner] post-storm fresh battle error: ${e.message}`);
  }

  const base = writeReports(run);
  const elapsed = ((Date.now() - t0) / 1000).toFixed(1);
  console.log(`[runner] done in ${elapsed}s`);
  console.log(`[runner] battles: total=${run.battles.total} finished=${run.battles.finished} surrendered=${run.battles.surrendered} aborted=${run.battles.aborted}`);
  console.log(`[runner] REST ${run.restRequests} req / ${run.restFailures} fail · WS ${run.wsSent} sent / ${run.wsReceived} recv / ${run.wsErrors} err`);
  console.log(`[runner] invariant violations: ${run.invariantViolations.length}`);
  console.log(`[runner] reports: ${base}.json / ${base}.md`);
}

if (require.main === module) {
  main().catch((e) => {
    console.error('[runner] fatal:', e);
    process.exit(1);
  });
}

module.exports = { parseArgs, makeRun, mergeVuMetrics, latencyTable, playlistFor };
