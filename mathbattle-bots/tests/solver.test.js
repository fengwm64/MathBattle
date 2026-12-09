'use strict';

const { test } = require('node:test');
const assert = require('node:assert/strict');

const {
  solvePrompt,
  makeWrongAnswer,
  evalExpr,
} = require('../solver.js');

const { BotAgent, QueueRefreshLoop, BOT_CONFIGS } = require('../bot-agent.js');

// ---------------------------------------------------------------------------
// ComparisonRecipe (modes 1, 2, 5, 6, 8, 13, 20, 21)
// ---------------------------------------------------------------------------

test('ComparisonRecipe: integer comparisons', () => {
  assert.equal(solvePrompt('5 {BANK} 3', { format: 'RELATION' }), '>');
  assert.equal(solvePrompt('3 {BANK} 5', { format: 'RELATION' }), '<');
  assert.equal(solvePrompt('7 {BANK} 7', { format: 'RELATION' }), '=');
  assert.equal(solvePrompt('0 {BANK} 10', { format: 'RELATION' }), '<');
  assert.equal(solvePrompt('1000 {BANK} 999', { format: 'RELATION' }), '>');
  assert.equal(solvePrompt('9999 {BANK} 10000', { format: 'RELATION' }), '<');
});

test('ComparisonRecipe: fraction comparisons (a/b {BANK} c/d)', () => {
  assert.equal(solvePrompt('2/3 {BANK} 4/6', { format: 'RELATION' }), '=');
  assert.equal(solvePrompt('3/4 {BANK} 2/3', { format: 'RELATION' }), '>');
  assert.equal(solvePrompt('1/2 {BANK} 3/4', { format: 'RELATION' }), '<');
  assert.equal(solvePrompt('7/8 {BANK} 1/8', { format: 'RELATION' }), '>');
});

test('ComparisonRecipe: decimal comparisons', () => {
  assert.equal(solvePrompt('0.5 {BANK} 0.75', { format: 'RELATION' }), '<');
  assert.equal(solvePrompt('12.5 {BANK} 12.5', { format: 'RELATION' }), '=');
  assert.equal(solvePrompt('3.14 {BANK} 3.13', { format: 'RELATION' }), '>');
  assert.equal(solvePrompt('0.10 {BANK} 0.09', { format: 'RELATION' }), '>');
});

// ---------------------------------------------------------------------------
// AddSubRecipe (modes 3, 4, 7, 9, 10, 14, 16)
// ---------------------------------------------------------------------------

test('AddSubRecipe: bounded add/sub', () => {
  assert.equal(solvePrompt('3 + 5 = {BANK}', { format: 'INTEGER' }), '8');
  assert.equal(solvePrompt('10 - 4 = {BANK}', { format: 'INTEGER' }), '6');
  assert.equal(solvePrompt('0 + 0 = {BANK}', { format: 'INTEGER' }), '0');
  assert.equal(solvePrompt('5 + 0 = {BANK}', { format: 'INTEGER' }), '5');
});

test('AddSubRecipe: carry/borrow within 100', () => {
  assert.equal(solvePrompt('46 + 27 = {BANK}', { format: 'INTEGER' }), '73');
  assert.equal(solvePrompt('82 - 47 = {BANK}', { format: 'INTEGER' }), '35');
  assert.equal(solvePrompt('9 + 91 = {BANK}', { format: 'INTEGER' }), '100');
});

test('AddSubRecipe: round hundreds/thousands', () => {
  assert.equal(solvePrompt('2300 + 4100 = {BANK}', { format: 'INTEGER' }), '6400');
  assert.equal(solvePrompt('9900 - 3200 = {BANK}', { format: 'INTEGER' }), '6700');
});

test('AddSubRecipe: multi-digit 2/3 digits', () => {
  assert.equal(solvePrompt('789 - 123 = {BANK}', { format: 'INTEGER' }), '666');
  assert.equal(solvePrompt('123 + 456 = {BANK}', { format: 'INTEGER' }), '579');
  assert.equal(solvePrompt('999 + 1 = {BANK}', { format: 'INTEGER' }), '1000');
});

// ---------------------------------------------------------------------------
// MulDivRecipe (modes 11, 12, 15, 17, 19, 23, 24, 27)
// ---------------------------------------------------------------------------

test('MulDivRecipe: table mul/div', () => {
  assert.equal(solvePrompt('6 × 7 = {BANK}', { format: 'INTEGER' }), '42');
  assert.equal(solvePrompt('56 ÷ 8 = {BANK}', { format: 'INTEGER' }), '7');
  assert.equal(solvePrompt('9 × 9 = {BANK}', { format: 'INTEGER' }), '81');
  assert.equal(solvePrompt('81 ÷ 9 = {BANK}', { format: 'INTEGER' }), '9');
});

test('MulDivRecipe: division with remainder (求商)', () => {
  assert.equal(solvePrompt('求商：45 ÷ 7 = {BANK} ...... 3', { format: 'INTEGER' }), '6');
  assert.equal(solvePrompt('求商：100 ÷ 9 = {BANK} ...... 1', { format: 'INTEGER' }), '11');
  assert.equal(solvePrompt('求商：8 ÷ 3 = {BANK} ...... 2', { format: 'INTEGER' }), '2');
});

test('MulDivRecipe: multi-digit mul/div', () => {
  assert.equal(solvePrompt('12 × 9 = {BANK}', { format: 'INTEGER' }), '108');
  assert.equal(solvePrompt('810 ÷ 9 = {BANK}', { format: 'INTEGER' }), '90');
  assert.equal(solvePrompt('99 × 99 = {BANK}', { format: 'INTEGER' }), '9801');
  assert.equal(solvePrompt('25 × 44 = {BANK}', { format: 'INTEGER' }), '1100');
});

// ---------------------------------------------------------------------------
// MixedAstRecipe (mode 18)
// ---------------------------------------------------------------------------

test('MixedAstRecipe: operator precedence', () => {
  assert.equal(solvePrompt('12 + 3 × 4 = {BANK}', { format: 'INTEGER' }), '24');
  assert.equal(solvePrompt('3 × 4 + 2 = {BANK}', { format: 'INTEGER' }), '14');
  assert.equal(solvePrompt('20 - 2 × 3 = {BANK}', { format: 'INTEGER' }), '14');
  assert.equal(solvePrompt('12 + 8 ÷ 4 = {BANK}', { format: 'INTEGER' }), '14');
  assert.equal(solvePrompt('16 ÷ 4 + 2 = {BANK}', { format: 'INTEGER' }), '6');
  assert.equal(solvePrompt('2 + 3 × 4 - 5 = {BANK}', { format: 'INTEGER' }), '9');
  assert.equal(solvePrompt('2 × 3 + 4 ÷ 2 = {BANK}', { format: 'INTEGER' }), '8');
  assert.equal(solvePrompt('24 ÷ 4 - 2 = {BANK}', { format: 'INTEGER' }), '4');
});

// ---------------------------------------------------------------------------
// FractionRecipe (modes 25, 30, 31)
// ---------------------------------------------------------------------------

test('FractionRecipe: same-denom add/sub (reduced, integer when denominator is 1)', () => {
  assert.equal(solvePrompt('1/4 + 1/4 = {BANK}', { format: 'FRACTION' }), '1/2');
  assert.equal(solvePrompt('1/3 + 1/3 = {BANK}', { format: 'FRACTION' }), '2/3');
  assert.equal(solvePrompt('3/4 - 1/4 = {BANK}', { format: 'FRACTION' }), '1/2');
  assert.equal(solvePrompt('2/5 + 3/5 = {BANK}', { format: 'INTEGER' }), '1');
});

test('FractionRecipe: unlike-denom add/sub', () => {
  assert.equal(solvePrompt('1/2 + 1/3 = {BANK}', { format: 'FRACTION' }), '5/6');
  assert.equal(solvePrompt('3/4 - 1/2 = {BANK}', { format: 'FRACTION' }), '1/4');
  assert.equal(solvePrompt('2/3 + 1/6 = {BANK}', { format: 'FRACTION' }), '5/6');
});

test('FractionRecipe: simplify & division (fn/fd = {BANK}, fn ÷ fd = {BANK})', () => {
  assert.equal(solvePrompt('4/8 = {BANK}', { format: 'FRACTION' }), '1/2');
  assert.equal(solvePrompt('6/9 = {BANK}', { format: 'FRACTION' }), '2/3');
  assert.equal(solvePrompt('4 ÷ 8 = {BANK}', { format: 'FRACTION' }), '1/2');
  assert.equal(solvePrompt('10 ÷ 15 = {BANK}', { format: 'FRACTION' }), '2/3');
});

// ---------------------------------------------------------------------------
// DecimalAndPiRecipe (modes 26, 28, 29, 33)
// ---------------------------------------------------------------------------

test('DecimalAndPiRecipe: exact integer results (no float noise)', () => {
  assert.equal(solvePrompt('1.2 + 0.8 = {BANK}', { format: 'INTEGER' }), '2');
  assert.equal(solvePrompt('0.5 + 0.5 = {BANK}', { format: 'INTEGER' }), '1');
  assert.equal(solvePrompt('1.5 - 0.5 = {BANK}', { format: 'INTEGER' }), '1');
  assert.equal(solvePrompt('1.25 × 8 = {BANK}', { format: 'INTEGER' }), '10');
  assert.equal(solvePrompt('4.5 ÷ 0.5 = {BANK}', { format: 'INTEGER' }), '9');
});

test('DecimalAndPiRecipe: 3.14 multiplications and squares', () => {
  assert.equal(solvePrompt('3.14 × 100 = {BANK}', { format: 'INTEGER' }), '314');
  assert.equal(solvePrompt('3.14 × 50 = {BANK}', { format: 'INTEGER' }), '157');
  assert.equal(solvePrompt('3.14 × 200 = {BANK}', { format: 'INTEGER' }), '628');
});

test('DecimalAndPiRecipe: FIXED_DIGIT_BLANK single-digit masking', () => {
  assert.equal(
    solvePrompt('12.5 + 3.4 = 1{BANK}.9', { format: 'FIXED_DIGIT_BLANK' }),
    '5'
  );
  assert.equal(
    solvePrompt('2.5 × 4 = 1{BANK}', { format: 'FIXED_DIGIT_BLANK' }),
    '0'
  );
  assert.equal(
    solvePrompt('3.14 × 2 = {BANK}.28', { format: 'FIXED_DIGIT_BLANK' }),
    '6'
  );
  assert.equal(
    solvePrompt('3.14 × 4 = 12.5{BANK}', { format: 'FIXED_DIGIT_BLANK' }),
    '6'
  );
  assert.equal(
    solvePrompt('3.14 × 9 = 2{BANK}.26', { format: 'FIXED_DIGIT_BLANK' }),
    '8'
  );
  assert.equal(
    solvePrompt('3.14 × 3² = 2{BANK}.26', { format: 'FIXED_DIGIT_BLANK' }),
    '8'
  );
  assert.equal(
    solvePrompt('3.14 × 8 = 25.1{BANK}', { format: 'FIXED_DIGIT_BLANK' }),
    '2'
  );
});

// ---------------------------------------------------------------------------
// PercentageRecipe (mode 32)
// ---------------------------------------------------------------------------

test('PercentageRecipe: all four subtypes', () => {
  assert.equal(solvePrompt('40 × 50% = {BANK}', { format: 'INTEGER' }), '20');
  assert.equal(solvePrompt('50% × 80 = {BANK}', { format: 'INTEGER' }), '40');
  assert.equal(solvePrompt('25 ÷ 50% = {BANK}', { format: 'INTEGER' }), '50');
  assert.equal(solvePrompt('0.5 = {BANK}%', { format: 'INTEGER' }), '50');
  assert.equal(solvePrompt('0.25 = {BANK}%', { format: 'INTEGER' }), '25');
  assert.equal(solvePrompt('1.5 = {BANK}%', { format: 'INTEGER' }), '150');
  assert.equal(solvePrompt('1.25 = {BANK}%', { format: 'INTEGER' }), '125');
});

// ---------------------------------------------------------------------------
// LargeNumberRecipe (mode 22)
// ---------------------------------------------------------------------------

test('LargeNumberRecipe: unit conversion', () => {
  assert.equal(solvePrompt('120000 = ({BANK}) 万', { format: 'INTEGER' }), '12');
  assert.equal(solvePrompt('300000000 = ({BANK}) 亿', { format: 'INTEGER' }), '3');
  assert.equal(solvePrompt('560000 = ({BANK}) 万', { format: 'INTEGER' }), '56');
});

test('LargeNumberRecipe: comparisons with 万/亿', () => {
  assert.equal(solvePrompt('2亿 {BANK} 9999万', { format: 'RELATION' }), '>');
  assert.equal(solvePrompt('1亿 {BANK} 10000万', { format: 'RELATION' }), '=');
  assert.equal(solvePrompt('5000万 {BANK} 3亿', { format: 'RELATION' }), '<');
  assert.equal(solvePrompt('9999万 {BANK} 1亿', { format: 'RELATION' }), '<');
});

// ---------------------------------------------------------------------------
// Solver robustness: no answerSpec given (infer from prompt)
// ---------------------------------------------------------------------------

test('solvePrompt infers format when answerSpec is absent', () => {
  assert.equal(solvePrompt('5 {BANK} 3'), '>');
  assert.equal(solvePrompt('3 + 5 = {BANK}'), '8');
  assert.equal(solvePrompt('1/2 + 1/3 = {BANK}'), '5/6');
  assert.equal(solvePrompt('12.5 + 3.4 = 1{BANK}.9'), '5');
  assert.equal(solvePrompt('120000 = ({BANK}) 万'), '12');
  assert.equal(solvePrompt('0.5 = {BANK}%'), '50');
});

// ---------------------------------------------------------------------------
// evalExpr sanity
// ---------------------------------------------------------------------------

test('evalExpr handles decimals, fractions, percent, units and squares exactly', () => {
  assert.equal(evalExpr('0.1 + 0.2').n, 3n);
  assert.equal(evalExpr('0.1 + 0.2').d, 10n);
  assert.equal(evalExpr('1/2 + 1/3').n, 5n);
  assert.equal(evalExpr('50%').n, 1n);
  assert.equal(evalExpr('50%').d, 2n);
  assert.equal(evalExpr('4²').n, 16n);
  assert.equal(evalExpr('2亿').n, 200000000n);
  assert.equal(evalExpr('9999万').n, 99990000n);
});

// ---------------------------------------------------------------------------
// makeWrongAnswer
// ---------------------------------------------------------------------------

test('makeWrongAnswer: RELATION', () => {
  assert.equal(makeWrongAnswer('>', { format: 'RELATION' }), '<');
  assert.equal(makeWrongAnswer('<', { format: 'RELATION' }), '=');
  assert.equal(makeWrongAnswer('=', { format: 'RELATION' }), '>');
});

test('makeWrongAnswer: INTEGER', () => {
  assert.equal(makeWrongAnswer('42', { format: 'INTEGER' }), '43');
  assert.equal(makeWrongAnswer('0', { format: 'INTEGER' }), '1');
});

test('makeWrongAnswer: FRACTION', () => {
  assert.equal(makeWrongAnswer('5/6', { format: 'FRACTION' }), '6/6');
  assert.equal(makeWrongAnswer('1/2', { format: 'FRACTION' }), '2/2');
});

test('makeWrongAnswer: FIXED_DIGIT_BLANK', () => {
  assert.equal(makeWrongAnswer('5', { format: 'FIXED_DIGIT_BLANK' }), '6');
  assert.equal(makeWrongAnswer('9', { format: 'FIXED_DIGIT_BLANK' }), '0');
});

test('makeWrongAnswer: DECIMAL', () => {
  assert.equal(makeWrongAnswer('6.28', { format: 'DECIMAL' }), '6.38');
});

test('makeWrongAnswer is always different from the correct answer', () => {
  const cases = [
    ['>', { format: 'RELATION' }],
    ['<', { format: 'RELATION' }],
    ['=', { format: 'RELATION' }],
    ['42', { format: 'INTEGER' }],
    ['5/6', { format: 'FRACTION' }],
    ['5', { format: 'FIXED_DIGIT_BLANK' }],
    ['6.28', { format: 'DECIMAL' }],
  ];
  for (const [correct, spec] of cases) {
    assert.notEqual(makeWrongAnswer(correct, spec), correct);
  }
});

// ---------------------------------------------------------------------------
// QueueRefreshLoop state transitions
// ---------------------------------------------------------------------------

function makeFakeScheduler() {
  const calls = { intervals: [], timeouts: [] };
  return {
    setInterval: (fn, ms) => {
      const h = { kind: 'interval', fn, ms };
      calls.intervals.push(h);
      return h;
    },
    clearInterval: () => {},
    setTimeout: (fn, ms) => {
      const h = { kind: 'timeout', fn, ms };
      calls.timeouts.push(h);
      return h;
    },
    clearTimeout: () => {},
    calls,
  };
}

test('QueueRefreshLoop: idle -> cancelSent -> joined transitions on 5500/100 cadence', () => {
  const scheduler = makeFakeScheduler();
  const cancelCalls = [];
  const joinCalls = [];

  const loop = new QueueRefreshLoop({
    setInterval: scheduler.setInterval,
    clearInterval: scheduler.clearInterval,
    setTimeout: scheduler.setTimeout,
    clearTimeout: scheduler.clearTimeout,
    onCancel: () => cancelCalls.push(1),
    onJoin: () => joinCalls.push(1),
  });

  assert.equal(loop.state, 'idle');

  loop.start();
  assert.equal(loop.state, 'idle', 'start schedules but does not fire immediately');
  assert.equal(scheduler.calls.intervals.length, 1);
  assert.equal(scheduler.calls.intervals[0].ms, 5500, 'cancel interval is 5500ms');

  // Fire the interval -> MATCH_CANCEL sent.
  scheduler.calls.intervals[0].fn();
  assert.equal(loop.state, 'cancelSent');
  assert.equal(cancelCalls.length, 1);
  assert.equal(joinCalls.length, 0);
  assert.equal(scheduler.calls.timeouts.length, 1);
  assert.equal(scheduler.calls.timeouts[0].ms, 100, 'gap before rejoin is 100ms');

  // Fire the gap -> fresh MATCH_JOIN sent.
  scheduler.calls.timeouts[0].fn();
  assert.equal(loop.state, 'joined');
  assert.equal(cancelCalls.length, 1);
  assert.equal(joinCalls.length, 1);

  // Next interval tick -> cancel again, then a fresh join.
  scheduler.calls.intervals[0].fn();
  assert.equal(loop.state, 'cancelSent');
  assert.equal(cancelCalls.length, 2);
  assert.equal(joinCalls.length, 1);
  assert.equal(scheduler.calls.timeouts.length, 2);

  scheduler.calls.timeouts[1].fn();
  assert.equal(loop.state, 'joined');
  assert.equal(cancelCalls.length, 2);
  assert.equal(joinCalls.length, 2);

  loop.stop();
});

test('QueueRefreshLoop: stop() then start() re-arms a fresh cycle', () => {
  const scheduler = makeFakeScheduler();
  const loop = new QueueRefreshLoop({
    setInterval: scheduler.setInterval,
    clearInterval: scheduler.clearInterval,
    setTimeout: scheduler.setTimeout,
    clearTimeout: scheduler.clearTimeout,
    onCancel: () => {},
    onJoin: () => {},
  });

  loop.start();
  assert.equal(scheduler.calls.intervals.length, 1);
  loop.stop();
  assert.equal(loop.state, 'idle');
  loop.start();
  assert.equal(scheduler.calls.intervals.length, 2, 'restart schedules a new interval');
});

test('BotAgent.send unpacks frame objects into top-level envelope fields', () => {
  const sent = [];
  const bot = new BotAgent({ playlistId: 1, mockUserKey: 'test', username: 'test', avgDelayMs: 2400, accuracy: 0.9 });
  bot.ws = { readyState: 1, send: (raw) => sent.push(JSON.parse(raw)) };
  bot.send({ type: 'AUTH', data: { token: 'abc', capabilities: ['HANDWRITING_17'] } });
  bot.send({ type: 'SUBMIT_ANSWER', battleId: 99, data: { questionIndex: 1, answer: '42' } });
  assert.equal(sent.length, 2);
  assert.equal(sent[0].type, 'AUTH');
  assert.deepEqual(sent[0].data, { token: 'abc', capabilities: ['HANDWRITING_17'] });
  assert.equal(sent[1].type, 'SUBMIT_ANSWER');
  assert.equal(sent[1].battleId, '99');
  assert.deepEqual(sent[1].data, { questionIndex: 1, answer: '42' });
});

test('BOT_CONFIGS uses disguised natural player nicknames with zero AI/bot markers', () => {
  assert.equal(BOT_CONFIGS.length, 5);
  const bannedRe = /ai|bot|陪练|机器人/i;
  for (const cfg of BOT_CONFIGS) {
    assert.ok(cfg.username.length >= 2 && cfg.username.length <= 20, `invalid length: ${cfg.username}`);
    assert.ok(!bannedRe.test(cfg.username), `AI/bot marker exposed in username: ${cfg.username}`);
  }
});

test('BotAgent.login syncs profile username via PUT only when mock-login returns a stale name', async () => {
  const savedFetch = global.fetch;
  const calls = [];

  try {
    // 1. Stale username returned -> PUT /api/v1/user/profile must run
    global.fetch = async (url, init) => {
      calls.push({ url, method: init.method, body: JSON.parse(init.body) });
      if (url.endsWith('/api/v1/auth/mock-login')) {
        return {
          ok: true,
          status: 200,
          json: async () => ({
            code: 0,
            data: {
              accessToken: 'tok-1',
              refreshToken: 'ref-1',
              user: { userId: '10', username: '小算童·AI' },
            },
          }),
        };
      }
      return {
        ok: true,
        status: 200,
        json: async () => ({ code: 0, data: { username: '橘子汽水' } }),
      };
    };

    const bot1 = new BotAgent(BOT_CONFIGS[0]);
    await bot1.login();
    assert.equal(calls.length, 2);
    assert.equal(calls[1].method, 'PUT');
    assert.ok(calls[1].url.endsWith('/api/v1/user/profile'));
    assert.deepEqual(calls[1].body, { username: BOT_CONFIGS[0].username });

    // 2. Username already up to date -> PUT skipped
    calls.length = 0;
    global.fetch = async (url, init) => {
      calls.push({ url, method: init.method });
      return {
        ok: true,
        status: 200,
        json: async () => ({
          code: 0,
          data: {
            accessToken: 'tok-2',
            refreshToken: 'ref-2',
            user: { userId: '10', username: BOT_CONFIGS[0].username },
          },
        }),
      };
    };

    const bot2 = new BotAgent(BOT_CONFIGS[0]);
    await bot2.login();
    assert.equal(calls.length, 1);
  } finally {
    global.fetch = savedFetch;
  }
});
