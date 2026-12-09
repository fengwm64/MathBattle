'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');

const {
  LatencyStats,
  percentiles,
  checkInvariants,
  AI_LEAK_PATTERNS,
} = require('../client.js');
const {
  solveQuestion,
  parseAvatarIndex,
  uniqueName,
} = require('../scenarios.js');
const { VirtualUser } = require('../client.js');
const { solvePrompt, makeWrongAnswer } = require('../../mathbattle-bots/solver.js');

test('LatencyStats: empty stats report nulls', () => {
  const s = new LatencyStats();
  assert.equal(s.count, 0);
  assert.equal(s.min, null);
  assert.equal(s.max, null);
  assert.equal(s.avg, null);
  assert.equal(s.p50, null);
  assert.equal(s.p95, null);
  assert.equal(s.p99, null);
});

test('LatencyStats: single sample', () => {
  const s = new LatencyStats();
  s.record(42);
  assert.equal(s.count, 1);
  assert.equal(s.min, 42);
  assert.equal(s.max, 42);
  assert.equal(s.avg, 42);
  assert.equal(s.p50, 42);
  assert.equal(s.p95, 42);
  assert.equal(s.p99, 42);
});

test('LatencyStats: percentiles on sorted input', () => {
  const s = new LatencyStats();
  for (let i = 1; i <= 100; i++) s.record(i);
  assert.equal(s.count, 100);
  assert.equal(s.min, 1);
  assert.equal(s.max, 100);
  assert.equal(s.avg, 50.5);
  assert.equal(s.p50, 50);
  assert.equal(s.p95, 95);
  assert.equal(s.p99, 99);
});

test('LatencyStats: ignores invalid samples', () => {
  const s = new LatencyStats();
  s.record(-1);
  s.record(NaN);
  s.record(Infinity);
  s.record(10);
  assert.equal(s.count, 1);
  assert.equal(s.min, 10);
});

test('percentiles: nearest-rank helper', () => {
  assert.equal(percentiles([1, 2, 3, 4, 5], 50), 3);
  assert.equal(percentiles([1, 2, 3, 4, 5], 100), 5);
  assert.equal(percentiles([1, 2, 3, 4, 5], 0), 1);
  assert.equal(percentiles([], 50), null);
});

test('checkInvariants: clean payload passes', () => {
  const payload = { username: '清风徐来', avatarUrl: '/assets/avatars/avatar-1.png', rating: 1500 };
  const r = checkInvariants(payload);
  assert.equal(r.ok, true);
  assert.equal(r.violations.length, 0);
});

test('checkInvariants: detects every AI leak pattern', () => {
  for (const p of AI_LEAK_PATTERNS) {
    const r = checkInvariants({ username: `x${p}y` });
    assert.equal(r.ok, false, `expected violation for ${p}`);
    assert.ok(r.violations.includes(p));
  }
});

test('checkInvariants: handles null / undefined / primitives', () => {
  assert.equal(checkInvariants(null).ok, true);
  assert.equal(checkInvariants(undefined).ok, true);
  assert.equal(checkInvariants('普通字符串').ok, true);
  assert.equal(checkInvariants('对手是AI 对手').ok, false);
});

test('solver integration: INTEGER prompt', () => {
  const q = { prompt: '12 + 3 × 4 = {BANK}', answerSpec: { format: 'INTEGER' } };
  const s = solveQuestion(q);
  assert.equal(s.correct, '24');
  assert.equal(s.wrong, '25');
  assert.notEqual(s.wrong, s.correct);
});

test('solver integration: RELATION prompt', () => {
  const q = { prompt: '5 {BANK} 3', answerSpec: { format: 'RELATION' } };
  const s = solveQuestion(q);
  assert.equal(s.correct, '>');
  assert.equal(s.wrong, '<');
});

test('solver integration: FRACTION prompt', () => {
  const q = { prompt: '1/2 + 1/4 = {BANK}', answerSpec: { format: 'FRACTION' } };
  const s = solveQuestion(q);
  assert.equal(s.correct, '3/4');
  assert.notEqual(s.wrong, s.correct);
});

test('solver integration: makeWrongAnswer differs for INTEGER', () => {
  assert.equal(makeWrongAnswer('24', { format: 'INTEGER' }), '25');
  assert.equal(makeWrongAnswer('-3', { format: 'INTEGER' }), '-2');
});

test('solver integration: makeWrongAnswer cycles RELATION symbols', () => {
  assert.equal(makeWrongAnswer('>', { format: 'RELATION' }), '<');
  assert.equal(makeWrongAnswer('<', { format: 'RELATION' }), '=');
  assert.equal(makeWrongAnswer('=', { format: 'RELATION' }), '>');
});

test('solver integration: FIXED_DIGIT_BLANK wrong answer', () => {
  assert.equal(makeWrongAnswer('7', { format: 'FIXED_DIGIT_BLANK' }), '8');
  assert.equal(makeWrongAnswer('9', { format: 'FIXED_DIGIT_BLANK' }), '0');
});

test('parseAvatarIndex: parses preset paths only', () => {
  assert.equal(parseAvatarIndex('/assets/avatars/avatar-3.png'), 3);
  assert.equal(parseAvatarIndex('/assets/avatars/avatar-8.png'), 8);
  assert.equal(parseAvatarIndex('http://x/y.png'), null);
  assert.equal(parseAvatarIndex('/assets/avatars/avatar-9.png'), null);
});

test('uniqueName: length within 2..20 and includes id', () => {
  const vu = { id: 7, runId: 'abc1234' };
  const n = uniqueName(vu);
  assert.ok(n.length >= 2 && n.length <= 20);
  assert.ok(n.includes('07'));
});

test('VirtualUser: mockUserKey uses runId and id', () => {
  const vu = new VirtualUser({ id: 3, runId: 'r1', host: '127.0.0.1' });
  assert.equal(vu.mockUserKey, 'loadtest-vu-r1-3');
});

test('VirtualUser: base/ws URLs derive from host', () => {
  const vu = new VirtualUser({ id: 0, runId: 'r', host: '192.168.1.5' });
  assert.equal(vu.baseUrl, 'http://192.168.1.5:8080');
  assert.equal(vu.wsUrl, 'ws://192.168.1.5:8081/ws');
});
