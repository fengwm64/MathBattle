const test = require("node:test");
const assert = require("node:assert/strict");

const logic = require("../utils/battle-logic.js");

test("decideInferenceMode maps all 5 server AnswerFormats without answer lengths", () => {
  assert.equal(
    logic.decideInferenceMode({ format: "RELATION", inputHint: "SINGLE_CHAR", maxLength: 1 }),
    "SINGLE_CHAR"
  );
  assert.equal(
    logic.decideInferenceMode({ format: "INTEGER", inputHint: "SINGLE_CHAR", maxLength: 1 }),
    "SINGLE_CHAR"
  );
  assert.equal(
    logic.decideInferenceMode({ format: "INTEGER", inputHint: "MULTI_CHAR", maxLength: 4 }),
    "MULTI_CHAR"
  );
  assert.equal(
    logic.decideInferenceMode({ format: "FRACTION", inputHint: "MULTI_CHAR", maxLength: 5 }),
    "MULTI_CHAR"
  );
  assert.equal(
    logic.decideInferenceMode({ format: "FIXED_DIGIT_BLANK", inputHint: "SINGLE_CHAR", maxLength: 1 }),
    "SINGLE_CHAR"
  );
  assert.equal(
    logic.decideInferenceMode({ format: "FIXED_DIGIT_BLANK", inputHint: "MULTI_CHAR", maxLength: 2 }),
    "MULTI_CHAR"
  );
  assert.equal(
    logic.decideInferenceMode({ format: "DECIMAL", inputHint: "KEYPAD_DECIMAL", maxLength: 8 }),
    "DECIMAL_KEYPAD"
  );
});

test("filterRecognizedBySpec enforces allowedChars and maxLength", () => {
  const spec = { allowedChars: "0123456789/", maxLength: 5 };
  assert.equal(logic.filterRecognizedBySpec(" 3 / 4x ", spec), "3/4");
  assert.equal(logic.filterRecognizedBySpec("1234567", spec), "12345");
});

test("stale recognition guard drops late callbacks across question switch and battle end", () => {
  const guard = logic.createStaleRecognitionGuard();
  guard.advance("1001", 1);
  const tokQ1 = guard.capture("1001", 1);
  assert.equal(guard.isValid(tokQ1), true);

  guard.advance("1001", 2);
  assert.equal(guard.isValid(tokQ1), false);

  const tokQ2 = guard.capture("1001", 2);
  assert.equal(guard.isValid(tokQ2), true);
  guard.invalidate();
  assert.equal(guard.isValid(tokQ2), false);
});

test("reconciliation tracker suppresses advisory MATCH_FOUND after terminal outcome", () => {
  const tracker = logic.createReconciliationTracker();
  assert.equal(tracker.shouldSuppressMatchFound("888"), false);

  const conf = tracker.reconcileActiveResponse({
    state: "CONFIRMED",
    battleId: "888",
    outcome: { battleId: "888", status: "FINISHED" }
  });
  assert.equal(conf.action, "SHOW_GAME_OVER");
  assert.equal(tracker.shouldSuppressMatchFound("888"), true);

  const staleActive = tracker.reconcileActiveResponse({
    state: "ACTIVE_ROOM",
    battleId: "888"
  });
  assert.equal(staleActive.action, "IDLE");

  assert.equal(
    tracker.reconcileActiveResponse({ state: "RECOVERING", retryAfterMs: 300 }).action,
    "RETRY"
  );
  assert.equal(
    tracker.reconcileActiveResponse({ state: "NOT_FOUND" }).action,
    "IDLE"
  );
});

test("formatStarLevel handles 0..100 scale and normalizePagination uses PageResult keys", () => {
  assert.equal(logic.formatStarLevel(95), 5);
  assert.equal(logic.formatStarLevel(75), 4);
  assert.equal(logic.formatStarLevel(52), 3);
  assert.equal(logic.formatStarLevel(31), 2);
  assert.equal(logic.formatStarLevel(12), 1);
  assert.equal(logic.formatStarLevel(4), 0);
  assert.equal(logic.formatStarLevel(10, 4), 4);

  const page = logic.normalizePagination({
    items: [{ id: 1 }, { id: 2 }],
    total: 15,
    page: 2,
    pageSize: 8,
    totalPages: 2
  });
  assert.equal(page.items.length, 2);
  assert.equal(page.total, 15);
  assert.equal(page.totalPages, 2);
});
