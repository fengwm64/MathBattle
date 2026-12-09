'use strict';

/**
 * solver.js
 *
 * Exact, zero-dependency math solver for all 33 MathBattle question modes.
 *
 * It mirrors the server-side question recipes (see
 * mathbattle-server/mathbattle-domain/.../question/recipes/*.java) and the
 * exact arithmetic rules in ExactMath.java / AnswerJudge.java so that the
 * answer string produced here is byte-for-byte what the server accepts.
 *
 * All arithmetic is done on exact rationals (BigInt numerator / denominator),
 * so decimal noise such as 0.30000000000000004 never appears.
 *
 * Public API:
 *   solvePrompt(prompt, answerSpec) -> string
 *   makeWrongAnswer(correctAnswer, answerSpec) -> string
 */

// ---------------------------------------------------------------------------
// Exact rational arithmetic (BigInt)
// ---------------------------------------------------------------------------

function gcdBig(a, b) {
  a = a < 0n ? -a : a;
  b = b < 0n ? -b : b;
  while (b !== 0n) {
    const t = a % b;
    a = b;
    b = t;
  }
  return a;
}

function reduceRat(n, d) {
  if (d === 0n) {
    throw new Error('Division by zero');
  }
  if (d < 0n) {
    n = -n;
    d = -d;
  }
  const g = gcdBig(n, d);
  return { n: n / g, d: d / g };
}

function ratFromInt(n) {
  return { n, d: 1n };
}

function addRat(a, b) {
  return reduceRat(a.n * b.d + b.n * a.d, a.d * b.d);
}

function subRat(a, b) {
  return reduceRat(a.n * b.d - b.n * a.d, a.d * b.d);
}

function mulRat(a, b) {
  return reduceRat(a.n * b.n, a.d * b.d);
}

function divRat(a, b) {
  if (b.n === 0n) {
    throw new Error('Division by zero');
  }
  return reduceRat(a.n * b.d, a.d * b.n);
}

function negRat(a) {
  return { n: -a.n, d: a.d };
}

function compareRat(a, b) {
  const lhs = a.n * b.d;
  const rhs = b.n * a.d;
  if (lhs > rhs) return '>';
  if (lhs < rhs) return '<';
  return '=';
}

/**
 * Parse a plain integer or decimal literal ("3.14", "0.5", "12", "1.0") into
 * an exact rational.
 */
function parseDecimalStr(s) {
  s = String(s).trim();
  if (s.includes('.')) {
    const dot = s.indexOf('.');
    const intPart = s.slice(0, dot);
    const fracPart = s.slice(dot + 1);
    const den = 10n ** BigInt(fracPart.length);
    const num = BigInt(intPart || '0') * den + BigInt(fracPart || '0');
    return reduceRat(num, den);
  }
  return ratFromInt(BigInt(s));
}

/**
 * Format a rational as an integer string (throws if it is not integral).
 */
function ratToIntString(r) {
  if (r.d !== 1n) {
    throw new Error('Expected integer result, got ' + r.n + '/' + r.d);
  }
  return r.n.toString();
}

/**
 * Format a rational as a plain, terminating decimal string, stripping
 * trailing zeros exactly like ExactMath.formatDecimal in the server.
 * (All decimals in this domain have denominators of only 2s and 5s, so they
 * always terminate; a rounding fallback is included defensively.)
 */
function ratToDecimalPlain(r) {
  if (r.d === 1n) return r.n.toString();
  let n = r.n;
  const d = r.d;
  if (n === 0n) return '0';
  const neg = n < 0n;
  if (neg) n = -n;

  const intPart = n / d;
  const fracNum = n % d;

  let rem = d;
  let twos = 0;
  let fives = 0;
  while (rem % 2n === 0n) { rem /= 2n; twos++; }
  while (rem % 5n === 0n) { rem /= 5n; fives++; }

  let result;
  if (rem === 1n) {
    // Terminating decimal.
    const places = Math.max(twos, fives);
    const scale = 10n ** BigInt(places);
    const frac = (fracNum * scale) / d;
    let fracStr = frac.toString().padStart(places, '0').replace(/0+$/, '');
    result = intPart.toString() + (fracStr.length ? '.' + fracStr : '');
  } else {
    // Non-terminating (should never happen here); round to 12 places.
    const scale = 10n ** 12n;
    let frac = (fracNum * scale) / d;
    const nextDigit = ((fracNum * scale * 10n) / d) % 10n;
    if (nextDigit >= 5n) frac += 1n;
    let fracStr = frac.toString().padStart(12, '0').replace(/0+$/, '');
    result = intPart.toString() + (fracStr.length ? '.' + fracStr : '');
  }
  return (neg ? '-' : '') + result;
}

/**
 * Format a rational as a reduced fraction, or a plain integer when the
 * denominator reduces to 1 ("1/2", "3/4", "5").
 */
function ratToDisplayString(r) {
  if (r.d === 1n) return r.n.toString();
  return r.n.toString() + '/' + r.d.toString();
}

// ---------------------------------------------------------------------------
// Tokenizer + recursive-descent parser (exact, precedence-aware)
// ---------------------------------------------------------------------------

const OP_CHARS = new Set(['+', '-', '×', '÷', '*', '/']);

function tokenize(str) {
  const tokens = [];
  let i = 0;
  const n = str.length;
  while (i < n) {
    const c = str[i];
    if (c === ' ' || c === '\t' || c === '\u00a0') {
      i++;
      continue;
    }
    if (OP_CHARS.has(c)) {
      tokens.push({ t: 'op', v: c });
      i++;
      continue;
    }
    if (c === '(') { tokens.push({ t: 'lp' }); i++; continue; }
    if (c === ')') { tokens.push({ t: 'rp' }); i++; continue; }
    if (c === '%') { tokens.push({ t: 'pct' }); i++; continue; }
    if (c === '²') { tokens.push({ t: 'sq' }); i++; continue; }
    if (c === '万') { tokens.push({ t: 'wan' }); i++; continue; }
    if (c === '亿') { tokens.push({ t: 'yi' }); i++; continue; }

    if (/[0-9]/.test(c) || c === '.') {
      let j = i;
      while (j < n && /[0-9]/.test(str[j])) j++;
      if (j < n && str[j] === '.') {
        j++;
        while (j < n && /[0-9]/.test(str[j])) j++;
      }
      const numStr = str.slice(i, j);
      // Fraction literal "a/b" (no spaces) vs. "/" division operator.
      if (j < n && str[j] === '/' && j + 1 < n && /[0-9]/.test(str[j + 1])) {
        j++; // consume '/'
        let k = j;
        while (k < n && /[0-9]/.test(str[k])) k++;
        const denStr = str.slice(j, k);
        i = k;
        tokens.push({ t: 'num', v: reduceRat(BigInt(numStr), BigInt(denStr)) });
      } else {
        i = j;
        tokens.push({ t: 'num', v: parseDecimalStr(numStr) });
      }
      continue;
    }

    // Unknown character: skip defensively.
    i++;
  }
  return tokens;
}

function parseTokens(tokens) {
  let pos = 0;
  const peek = () => tokens[pos];
  const next = () => tokens[pos++];

  function parseExpr() {
    let left = parseTerm();
    while (peek() && peek().t === 'op' && (peek().v === '+' || peek().v === '-')) {
      const op = next().v;
      const right = parseTerm();
      left = op === '+' ? addRat(left, right) : subRat(left, right);
    }
    return left;
  }

  function parseTerm() {
    let left = parseFactor();
    while (
      peek() &&
      peek().t === 'op' &&
      (peek().v === '×' || peek().v === '÷' || peek().v === '*' || peek().v === '/')
    ) {
      const op = next().v;
      const right = parseFactor();
      left = op === '×' || op === '*' ? mulRat(left, right) : divRat(left, right);
    }
    return left;
  }

  function parseFactor() {
    const t = peek();
    if (!t) throw new Error('Unexpected end of expression');
    let base;
    if (t.t === 'lp') {
      next();
      base = parseExpr();
      if (peek() && peek().t === 'rp') next();
    } else if (t.t === 'num') {
      next();
      base = t.v;
    } else if (t.t === 'op' && t.v === '-') {
      next();
      base = negRat(parseFactor());
    } else if (t.t === 'op' && t.v === '+') {
      next();
      base = parseFactor();
    } else {
      throw new Error('Unexpected token: ' + JSON.stringify(t));
    }

    // Postfix modifiers: %, ², 万, 亿.
    while (peek()) {
      const p = peek();
      if (p.t === 'pct') {
        next();
        base = divRat(base, ratFromInt(100n));
      } else if (p.t === 'sq') {
        next();
        base = mulRat(base, base);
      } else if (p.t === 'wan') {
        next();
        base = mulRat(base, ratFromInt(10000n));
      } else if (p.t === 'yi') {
        next();
        base = mulRat(base, ratFromInt(100000000n));
      } else {
        break;
      }
    }
    return base;
  }

  const result = parseExpr();
  return result;
}

/**
 * Evaluate an exact arithmetic expression string ("12 + 3 × 4", "3.14 × 4²",
 * "50% × 80", "2亿") into a rational { n, d }.
 */
function evalExpr(str) {
  if (typeof str !== 'string') throw new TypeError('expr must be a string');
  const tokens = tokenize(str);
  if (tokens.length === 0) throw new Error('Empty expression');
  return parseTokens(tokens);
}

// ---------------------------------------------------------------------------
// Per-format solvers
// ---------------------------------------------------------------------------

function solveRelation(p) {
  const idx = p.indexOf('{BANK}');
  if (idx < 0) throw new Error('No {BANK} in relation prompt: ' + p);
  const left = p.slice(0, idx).trim();
  const right = p.slice(idx + '{BANK}'.length).trim();
  return compareRat(evalExpr(left), evalExpr(right));
}

function solveQuotient(p) {
  // "求商：45 ÷ 7 = {BANK} ...... 3" -> integer quotient (floor division).
  const m = p.match(/求商：\s*(\d+)\s*÷\s*(\d+)\s*=\s*\{BANK\}/);
  if (m) {
    const a = BigInt(m[1]);
    const b = BigInt(m[2]);
    return (a / b).toString();
  }
  const body = p.replace(/^求商：/, '');
  const eq = body.indexOf('=');
  const left = body.slice(0, eq).trim();
  return ratToIntString(evalExpr(left));
}

function solveFixedBlank(p) {
  // "12.5 + 3.4 = 1{BANK}.9" or "2.5 × 4 = 1{BANK}".
  const eq = p.indexOf('=');
  const left = p.slice(0, eq).trim();
  const right = p.slice(eq + 1).trim();
  const val = evalExpr(left);
  const plain = ratToDecimalPlain(val);
  const blankIdx = right.indexOf('{BANK}');
  if (blankIdx < 0 || blankIdx >= plain.length) {
    throw new Error(
      'Cannot locate blank in masked result "' + p + '" (computed "' + plain + '")'
    );
  }
  return plain[blankIdx];
}

function isMasked(p) {
  const eq = p.indexOf('=');
  if (eq < 0) return false;
  const right = p.slice(eq + 1).trim();
  return right.includes('{BANK}') && right !== '{BANK}';
}

/**
 * Solve any generated prompt across all 33 modes.
 *
 * @param {string} prompt  e.g. "12 + 3 × 4 = {BANK}", "3/4 {BANK} 2/3"
 * @param {{format?: string, [k: string]: any}} answerSpec  client answer spec
 * @returns {string} the exact answer the server's AnswerJudge accepts
 */
function solvePrompt(prompt, answerSpec) {
  if (typeof prompt !== 'string') throw new TypeError('prompt must be a string');
  const p = prompt.trim();
  const format = answerSpec && answerSpec.format ? answerSpec.format : null;

  // Relations have no "=" in the prompt ("5 {BANK} 3").
  if (format === 'RELATION' || (format === null && !p.includes('='))) {
    return solveRelation(p);
  }

  if (p.startsWith('求商：')) {
    return solveQuotient(p);
  }

  // Large-number unit conversion: "120000 = ({BANK}) 万".
  const large = p.match(/^(.+?)\s*=\s*\(\{BANK\}\)\s*(万|亿)\s*$/);
  if (large) {
    const val = evalExpr(large[1]);
    const divisor = large[2] === '万' ? 10000n : 100000000n;
    return ratToIntString(divRat(val, ratFromInt(divisor)));
  }

  // Decimal/percent conversion: "0.5 = {BANK}%".
  const pct = p.match(/^(.+?)\s*=\s*\{BANK\}%\s*$/);
  if (pct) {
    const val = evalExpr(pct[1]);
    return ratToIntString(mulRat(val, ratFromInt(100n)));
  }

  // FIXED_DIGIT_BLANK masks a single digit inside a decimal result.
  if (format === 'FIXED_DIGIT_BLANK' || (format === null && isMasked(p))) {
    return solveFixedBlank(p);
  }

  const eq = p.lastIndexOf('=');
  if (eq < 0) {
    return solveRelation(p);
  }
  const left = p.slice(0, eq).trim();
  const val = evalExpr(left);
  if (format === 'FRACTION') return ratToDisplayString(val);
  if (format === 'DECIMAL') return ratToDecimalPlain(val);
  if (format === 'INTEGER') return ratToIntString(val);
  // No answerSpec: infer INTEGER / FRACTION / DECIMAL from the expression.
  if (val.d === 1n) return val.n.toString();
  return left.includes('.') ? ratToDecimalPlain(val) : ratToDisplayString(val);
}

// ---------------------------------------------------------------------------
// Plausible wrong-answer generator
// ---------------------------------------------------------------------------

/**
 * Produce a plausible-but-wrong answer for the given correct answer.
 */
function makeWrongAnswer(correctAnswer, answerSpec) {
  const ans = String(correctAnswer).trim();
  const format = answerSpec && answerSpec.format ? answerSpec.format : null;

  if (format === 'RELATION') {
    const syms = ['>', '<', '='];
    const idx = syms.indexOf(ans);
    return syms[(idx + 1) % 3];
  }
  if (format === 'FIXED_DIGIT_BLANK') {
    if (/^\d$/.test(ans)) return String((Number(ans) + 1) % 10);
    return ans;
  }
  if (format === 'FRACTION') {
    const m = ans.match(/^(\d+)\/(\d+)$/);
    if (m) {
      const num = BigInt(m[1]);
      const den = BigInt(m[2]);
      return (num + 1n).toString() + '/' + den.toString();
    }
    return ans;
  }
  if (format === 'DECIMAL') {
    const d = Number(ans);
    if (Number.isFinite(d)) return String(d + 0.1);
    return ans;
  }
  // INTEGER or unknown: off-by-one.
  if (/^-?\d+$/.test(ans)) {
    return (BigInt(ans) + 1n).toString();
  }
  return ans;
}

module.exports = {
  solvePrompt,
  makeWrongAnswer,
  // Exposed for tests / reuse.
  evalExpr,
  gcdBig,
  ratToDecimalPlain,
  ratToDisplayString,
  compareRat,
};
