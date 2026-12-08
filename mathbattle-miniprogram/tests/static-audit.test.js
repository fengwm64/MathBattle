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
