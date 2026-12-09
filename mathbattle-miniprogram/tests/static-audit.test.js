const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const { execFileSync } = require("node:child_process");

const ROOT = path.resolve(__dirname, "..");

function walkFiles(dir, result = []) {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    if (entry.name === ".git" || entry.name === "node_modules") continue;
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      walkFiles(full, result);
    } else {
      result.push(full);
    }
  }
  return result;
}

test("all JS files pass Node syntax check and contain zero legacy bugs or banned APIs", () => {
  const allFiles = walkFiles(ROOT).filter((f) => !f.startsWith(path.join(ROOT, "tests")));
  const jsFiles = allFiles.filter((f) => f.endsWith(".js"));
  assert.ok(jsFiles.length >= 12);

  for (const f of jsFiles) {
    execFileSync(process.execPath, ["--check", f], { stdio: "pipe" });
    const content = fs.readFileSync(f, "utf8");
    assert.ok(!content.includes("mathbattle.fnas64.xin"), `Legacy domain leaked in ${f}`);
    assert.ok(!content.includes("oss.fnas64.xin"), `Legacy OSS URL leaked in ${f}`);
    assert.ok(!content.includes("wx.getSystemInfoSync"), `Deprecated getSystemInfoSync in ${f}`);
    assert.ok(!content.includes("wx.chooseImage"), `Deprecated chooseImage in ${f}`);
  }
});

test("battle and loading pages contain zero solution or client-side opponent leakage", () => {
  const dirs = [
    path.join(ROOT, "pages", "battle"),
    path.join(ROOT, "pages", "loading")
  ];
  for (const dir of dirs) {
    for (const f of walkFiles(dir)) {
      if (!f.endsWith(".js") && !f.endsWith(".wxml")) continue;
      const content = fs.readFileSync(f, "utf8");
      assert.ok(!content.includes("correct_answer"), `correct_answer reference in ${f}`);
      assert.ok(!content.includes("opponentAnswers"), `opponentAnswers simulation in ${f}`);
    }
  }
});

test("all WXML templates avoid wx:for+conditional conflicts, bare touchcancel, and empty handlers", () => {
  const allFiles = walkFiles(ROOT).filter((f) => !f.startsWith(path.join(ROOT, "tests")));
  const wxmlFiles = allFiles.filter((f) => f.endsWith(".wxml"));
  assert.ok(wxmlFiles.length >= 6);

  for (const f of wxmlFiles) {
    const content = fs.readFileSync(f, "utf8");
    const tags = content.match(/<[^!\/][^>]*>/g) || [];
    for (const tag of tags) {
      const hasFor = /\bwx:for\s*=/.test(tag);
      const hasCond = /\bwx:(?:if|elif|else)\b/.test(tag);
      assert.ok(!(hasFor && hasCond), `wx:for combined with wx:if/elif/else in ${f}: ${tag}`);
      assert.ok(!/\s+touchcancel\s*=/.test(tag), `Bare touchcancel without bind/catch in ${f}: ${tag}`);
      assert.ok(!/\b(?:bind|catch)[a-zA-Z]*\s*=\s*""/.test(tag), `Empty event handler in ${f}: ${tag}`);
    }
  }
});

test("all referenced /assets/... files exist on disk", () => {
  const allFiles = walkFiles(ROOT).filter((f) => !f.startsWith(path.join(ROOT, "tests")));
  const checkedExts = /\.(wxml|js|json|wxss)$/;
  let checkedCount = 0;

  for (const f of allFiles) {
    if (!checkedExts.test(f)) continue;
    const content = fs.readFileSync(f, "utf8");
    const matches = content.match(/\/assets\/[A-Za-z0-9_.\-\u4e00-\u9fff\/]+/g) || [];
    for (const assetPath of matches) {
      checkedCount += 1;
      const diskPath = path.join(ROOT, assetPath.slice(1));
      assert.ok(fs.existsSync(diskPath), `Missing asset ${assetPath} referenced in ${f}`);
    }
  }
  assert.ok(checkedCount > 0, "Expected at least one /assets/ reference in miniprogram");
});

test("errorbook delegates vertical scroll to scroll-view with bottom pagination for Skyline & WebView", () => {
  const errWxml = fs.readFileSync(path.join(ROOT, "pages", "errorbook", "errorbook.wxml"), "utf8");
  const errJson = JSON.parse(fs.readFileSync(path.join(ROOT, "pages", "errorbook", "errorbook.json"), "utf8"));
  assert.equal(errJson.disableScroll, true);
  assert.ok(errWxml.includes('scroll-y="true"'), "errorbook.wxml must contain vertical scroll-view");
  assert.ok(errWxml.includes('bindscrolltolower="loadMoreErrors"'), "errorbook.wxml must trigger pagination on scroll");
});

test("pages contain zero user-visible AI/bot identity leaks", () => {
  const banned = ["AI 陪练", "AI陪练", "AI 对手", "🤖", "·AI"];
  for (const f of walkFiles(path.join(ROOT, "pages"))) {
    if (!f.endsWith(".js") && !f.endsWith(".wxml")) continue;
    const content = fs.readFileSync(f, "utf8");
    for (const token of banned) {
      assert.ok(!content.includes(token), `AI/bot leak '${token}' in ${f}`);
    }
  }
});

test("WXSS stylesheets avoid Skyline-unsupported inset shorthand", () => {
  const allFiles = walkFiles(ROOT).filter((f) => f.endsWith(".wxss"));
  assert.ok(allFiles.length >= 5);
  for (const f of allFiles) {
    const content = fs.readFileSync(f, "utf8");
    assert.ok(!/\binset\s*:/.test(content), `Skyline-unsupported 'inset:' shorthand in ${f}`);
  }
});

const legacyInference = path.resolve(
  ROOT,
  "..",
  "source",
  "frontend",
  "pages",
  "battle",
  "utils",
  "inference.js"
);

test(
  "legacy source/frontend remains completely untouched",
  { skip: !fs.existsSync(legacyInference) },
  () => {
    const raw = fs.readFileSync(legacyInference, "utf8");
    assert.ok(raw.includes("imageDataToBase64"), "source/frontend should remain untouched legacy baseline");
  }
);
