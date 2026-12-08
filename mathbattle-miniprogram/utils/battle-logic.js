// utils/battle-logic.js
// Pure client domain helpers (zero wx.* dependencies so Node 22 unit tests run directly).

function parsePromptWithBlank(prompt) {
  const text = typeof prompt === "string" ? prompt : "";
  const idx = text.indexOf("{BANK}");
  if (idx === -1) {
    return { before: text, after: "", hasBlank: false };
  }
  return {
    before: text.slice(0, idx),
    after: text.slice(idx + 6),
    hasBlank: true
  };
}

/**
 * Determines inference strategy purely from server-supplied AnswerSpec.
 * NEVER reads any answer length or solution field.
 */
function decideInferenceMode(answerSpec) {
  if (!answerSpec || typeof answerSpec !== "object") {
    return "MULTI_CHAR";
  }
  if (answerSpec.format === "DECIMAL" || answerSpec.inputHint === "KEYPAD_DECIMAL") {
    return "DECIMAL_KEYPAD";
  }
  if (answerSpec.format === "RELATION" || answerSpec.inputHint === "SINGLE_CHAR") {
    return "SINGLE_CHAR";
  }
  return "MULTI_CHAR";
}

function filterRecognizedBySpec(rawText, answerSpec) {
  const cleaned = String(rawText || "").replace(/\s+/g, "");
  if (!cleaned) return "";
  const allowed = answerSpec && typeof answerSpec.allowedChars === "string" ? answerSpec.allowedChars : "";
  let filtered = "";
  for (let i = 0; i < cleaned.length; i++) {
    const ch = cleaned[i];
    if (!allowed || allowed.indexOf(ch) !== -1) {
      filtered += ch;
    }
  }
  const maxLen = answerSpec && Number(answerSpec.maxLength) > 0 ? Number(answerSpec.maxLength) : 0;
  if (maxLen > 0 && filtered.length > maxLen) {
    filtered = filtered.slice(0, maxLen);
  }
  return filtered;
}

/**
 * Guards async MobileNetV3 callbacks against stale question/battle transitions.
 */
function createStaleRecognitionGuard() {
  const state = {
    battleId: null,
    questionIndex: null,
    seq: 0
  };

  function normBattle(battleId) {
    return battleId === null || battleId === undefined ? "" : String(battleId);
  }

  return {
    advance(battleId, questionIndex) {
      state.battleId = normBattle(battleId);
      state.questionIndex = Number(questionIndex);
      state.seq += 1;
      return state.seq;
    },
    capture(battleId, questionIndex) {
      const b = normBattle(battleId);
      const q = Number(questionIndex);
      if (state.battleId === null) {
        state.battleId = b;
        state.questionIndex = q;
        state.seq += 1;
      }
      return Object.freeze({
        battleId: b,
        questionIndex: q,
        seq: state.seq
      });
    },
    invalidate() {
      state.battleId = null;
      state.questionIndex = null;
      state.seq += 1;
    },
    isValid(token) {
      if (!token || state.battleId === null) {
        return false;
      }
      return (
        state.battleId === token.battleId &&
        state.questionIndex === token.questionIndex &&
        state.seq === token.seq
      );
    }
  };
}

/**
 * Implements Codex v3.12 advisory MATCH_FOUND reconciliation & stale-event suppression.
 */
function createReconciliationTracker() {
  const observedTerminalBattles = new Set();

  function normId(battleId) {
    return battleId === null || battleId === undefined || battleId === "" ? null : String(battleId);
  }

  return {
    markTerminal(battleId) {
      const id = normId(battleId);
      if (id !== null) {
        observedTerminalBattles.add(id);
      }
    },
    isTerminal(battleId) {
      const id = normId(battleId);
      return id !== null && observedTerminalBattles.has(id);
    },
    shouldSuppressMatchFound(battleId) {
      const id = normId(battleId);
      return id !== null && observedTerminalBattles.has(id);
    },
    reconcileActiveResponse(resp) {
      if (!resp || !resp.state) {
        return { action: "IDLE", retryAfterMs: 0, payload: resp || null };
      }
      switch (resp.state) {
        case "ACTIVE_ROOM":
          if (this.shouldSuppressMatchFound(resp.battleId)) {
            return { action: "IDLE", retryAfterMs: 0, payload: resp };
          }
          return { action: "OPEN_ROOM", retryAfterMs: 0, payload: resp };
        case "CONFIRMED":
          this.markTerminal(resp.battleId || (resp.outcome && resp.outcome.battleId));
          return { action: "SHOW_GAME_OVER", retryAfterMs: 0, payload: resp };
        case "SETTLING":
          return { action: "RETRY", retryAfterMs: resp.retryAfterMs || 400, payload: resp };
        case "RECOVERING":
          return { action: "RETRY", retryAfterMs: resp.retryAfterMs || 500, payload: resp };
        case "MATCHING":
          return { action: "KEEP_MATCHING", retryAfterMs: resp.retryAfterMs || 1000, payload: resp };
        case "NOT_FOUND":
        default:
          return { action: "IDLE", retryAfterMs: 0, payload: resp };
      }
    }
  };
}

/**
 * Star calculation aligned with backend 0..100 percentile scale.
 */
function formatStarLevel(percentile, serverStarLevel) {
  if (Number.isInteger(serverStarLevel) && serverStarLevel >= 0) {
    return Math.min(5, serverStarLevel);
  }
  const p = Number(percentile);
  if (!Number.isFinite(p) || p < 0) return 0;
  if (p >= 90) return 5;
  if (p >= 70) return 4;
  if (p >= 50) return 3;
  if (p >= 30) return 2;
  if (p >= 10) return 1;
  return 0;
}

/**
 * Normalizes backend PageResult { items, total, page, pageSize, totalPages }.
 */
function normalizePagination(pageResult) {
  const src = pageResult && typeof pageResult === "object" ? pageResult : {};
  const items = Array.isArray(src.items) ? src.items : [];
  const pageSize = Math.max(1, Number(src.pageSize) || 10);
  const total = Math.max(0, Number(src.total !== undefined ? src.total : items.length));
  const computedPages = Math.max(1, Math.ceil(total / pageSize));
  const totalPages = Math.max(1, Number(src.totalPages || computedPages));
  const page = Math.max(1, Number(src.page) || 1);
  return { items, total, page, pageSize, totalPages };
}

function generateClientId(prefix) {
  const p = prefix || "id";
  const rand = Math.random().toString(36).slice(2, 10);
  return `${p}-${Date.now()}-${rand}`;
}

module.exports = {
  parsePromptWithBlank,
  decideInferenceMode,
  filterRecognizedBySpec,
  createStaleRecognitionGuard,
  createReconciliationTracker,
  formatStarLevel,
  normalizePagination,
  generateClientId
};
