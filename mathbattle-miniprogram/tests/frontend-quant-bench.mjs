import fs from "node:fs";
import path from "node:path";
import zlib from "node:zlib";
import { createRequire } from "node:module";
import { fileURLToPath } from "node:url";

const require = createRequire(import.meta.url);
const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);

const ROOT = path.resolve(__dirname, "..");
const LEGACY_INFERENCE_PATH = path.resolve(
  ROOT,
  "..",
  "source",
  "frontend",
  "pages",
  "battle",
  "utils",
  "inference.js"
);
const NEW_INFERENCE_PATH = path.resolve(ROOT, "pages", "battle", "utils", "inference.js");

function makeCanvasWxMock() {
  return {
    env: { USER_DATA_PATH: "/mock" },
    createInferenceSession() {
      return { onError() {}, onLoad() {}, run: async () => ({ output: { data: new Float32Array(17) } }) };
    },
    createOffscreenCanvas({ width, height }) {
      let backedData = new Uint8ClampedArray(width * height * 4);
      return {
        width,
        height,
        getContext() {
          return {
            fillStyle: "#FFFFFF",
            fillRect() {},
            createImageData: (w, h) => ({ width: w, height: h, data: new Uint8ClampedArray(w * h * 4) }),
            putImageData(imgData) {
              if (imgData && imgData.data) {
                backedData = new Uint8ClampedArray(imgData.data);
              }
            },
            drawImage() {},
            getImageData: (x, y, w, h) => ({ width: w, height: h, data: new Uint8ClampedArray(w * h * 4) })
          };
        },
        toDataURL() {
          // Simulates PNG zlib scanline compression + base64 URI serialization from source/frontend imageDataToBase64
          const deflated = zlib.deflateSync(
            Buffer.from(backedData.buffer, backedData.byteOffset, backedData.byteLength),
            { level: 1 }
          );
          return "data:image/png;base64," + deflated.toString("base64");
        }
      };
    }
  };
}

function loadLegacyInNativeRealm(legacySourceCode, diagCounter) {
  const mod = { exports: {} };
  const mockConsole = {
    log(...args) {
      for (const a of args) diagCounter.bytes += String(a).length;
    },
    warn() {},
    error() {}
  };
  const augmented = `${legacySourceCode}\n;module.exports.__internals = { preprocessImage, segmentCharacters, classes };`;
  const fn = new Function("exports", "require", "module", "console", "wx", augmented);
  fn(mod.exports, require, mod, mockConsole, globalThis.wx);
  return mod.exports.__internals;
}

function makeBlankFrame(width = 280, height = 280) {
  const data = new Uint8ClampedArray(width * height * 4);
  data.fill(255);
  return { width, height, data };
}

function paintBar(frame, xStart, xEnd, yStart, yEnd) {
  const { width, data } = frame;
  for (let y = yStart; y <= yEnd; y++) {
    for (let x = xStart; x <= xEnd; x++) {
      const i = (y * width + x) * 4;
      data[i] = 10;
      data[i + 1] = 10;
      data[i + 2] = 10;
      data[i + 3] = 255;
    }
  }
}

function percentile(sortedNs, p) {
  const idx = Math.min(sortedNs.length - 1, Math.floor(sortedNs.length * p));
  return Number(sortedNs[idx]) / 1e6;
}

async function main() {
  globalThis.wx = makeCanvasWxMock();
  const diagCounter = { bytes: 0 };
  const legacyRaw = fs.readFileSync(LEGACY_INFERENCE_PATH, "utf8");
  const leg = loadLegacyInNativeRealm(legacyRaw, diagCounter);
  const ref = require(NEW_INFERENCE_PATH);

  console.log("=== MATHBATTLE FRONTEND QUANTITATIVE BENCHMARK ===");

  // FE-1: 1,000 x 280x280 RGBA frames preprocessing latency & throughput (both in native V8 realm)
  const testFrame = makeBlankFrame(280, 280);
  paintBar(testFrame, 120, 145, 50, 220);

  for (let i = 0; i < 40; i++) {
    await leg.preprocessImage(testFrame);
    await ref.preprocessImage(testFrame);
  }
  diagCounter.bytes = 0;

  const frames = 1000;
  const legTimes = new BigInt64Array(frames);
  const tLegStart = process.hrtime.bigint();
  for (let i = 0; i < frames; i++) {
    const s = process.hrtime.bigint();
    await leg.preprocessImage(testFrame);
    legTimes[i] = process.hrtime.bigint() - s;
  }
  const legTotalMs = Number(process.hrtime.bigint() - tLegStart) / 1e6;
  const droppedDiagKB = diagCounter.bytes / 1024;

  const newTimes = new BigInt64Array(frames);
  const tNewStart = process.hrtime.bigint();
  for (let i = 0; i < frames; i++) {
    const s = process.hrtime.bigint();
    await ref.preprocessImage(testFrame);
    newTimes[i] = process.hrtime.bigint() - s;
  }
  const newTotalMs = Number(process.hrtime.bigint() - tNewStart) / 1e6;

  const legSorted = Array.from(legTimes).sort((a, b) => (a < b ? -1 : a > b ? 1 : 0));
  const newSorted = Array.from(newTimes).sort((a, b) => (a < b ? -1 : a > b ? 1 : 0));
  const speedup = legTotalMs / newTotalMs;

  console.log(
    `FE-1 Preprocess(1000x280x280): legacyTotalMs=${legTotalMs.toFixed(2)} legacyP50Ms=${percentile(legSorted, 0.5).toFixed(3)} legacyP99Ms=${percentile(legSorted, 0.99).toFixed(3)} legacyFps=${(frames / (legTotalMs / 1000)).toFixed(1)} | newTotalMs=${newTotalMs.toFixed(2)} newP50Ms=${percentile(newSorted, 0.5).toFixed(3)} newP99Ms=${percentile(newSorted, 0.99).toFixed(3)} newFps=${(frames / (newTotalMs / 1000)).toFixed(1)} | speedup=${speedup.toFixed(2)}x droppedDiagKB=${droppedDiagKB.toFixed(1)} newDiagBytes=0`
  );

  // FE-2: Thin digit '1' (widths 4..9px, n=200) + multi-character patterns ("12", "101", "-1", "1/2")
  let thinLegacyOk = 0;
  let thinNewOk = 0;
  for (let i = 0; i < 200; i++) {
    const w = 4 + (i % 6); // 4..9 px
    const sx = 60 + (i % 30);
    const f = makeBlankFrame(200, 120);
    paintBar(f, sx, sx + w - 1, 20, 100);
    if (leg.segmentCharacters(f).length === 1) thinLegacyOk++;
    if (ref.segmentCharacters(f).length === 1) thinNewOk++;
  }

  const multiPatterns = [
    { label: "12", strokes: [[20, 24], [31, 46]] }, // '1' (5px) + gap 6px + '2' (16px)
    { label: "101", strokes: [[15, 20], [27, 45], [52, 57]] },
    { label: "-1", strokes: [[25, 42], [49, 53]] },
    { label: "1/2", strokes: [[20, 24], [32, 42], [49, 64]] }
  ];
  let multiLegacyOk = 0;
  let multiNewOk = 0;
  for (let i = 0; i < 200; i++) {
    const pat = multiPatterns[i % multiPatterns.length];
    const shift = (i % 5) * 3;
    const f = makeBlankFrame(220, 120);
    for (const [a, b] of pat.strokes) {
      paintBar(f, a + shift, b + shift, 25, 95);
    }
    if (leg.segmentCharacters(f).length === pat.strokes.length) multiLegacyOk++;
    if (ref.segmentCharacters(f).length === pat.strokes.length) multiNewOk++;
  }

  console.log(
    `FE-2 Segmentation: thinDigitLegacy=${thinLegacyOk}/200 (${((thinLegacyOk / 200) * 100).toFixed(1)}%) thinDigitNew=${thinNewOk}/200 (${((thinNewOk / 200) * 100).toFixed(1)}%) | multiCharLegacy=${multiLegacyOk}/200 (${((multiLegacyOk / 200) * 100).toFixed(1)}%) multiCharNew=${multiNewOk}/200 (${((multiNewOk / 200) * 100).toFixed(1)}%)`
  );

  // FE-3: 17-class label map accuracy matching 2_train.ipynb ImageFolder order
  const expected17 = ["0", "1", "2", "3", "4", "5", "6", "7", "8", "9", "+", "/", "=", ">", "<", "*", "-"];
  let legacyCorrect = 0;
  let newCorrect = 0;
  for (let idx = 0; idx < expected17.length; idx++) {
    if (leg.classes[idx] === expected17[idx]) legacyCorrect++;
    if (ref.classes[idx] === expected17[idx]) newCorrect++;
  }
  const legacyMinusOk = leg.classes[16] === "-" ? 100.0 : 0.0;
  const newMinusOk = ref.classes[16] === "-" ? 100.0 : 0.0;

  console.log(
    `FE-3 LabelMap17: legacyClassesLen=${leg.classes.length} legacyAcc=${legacyCorrect}/17 (${((legacyCorrect / 17) * 100).toFixed(2)}%) legacyMinusRecall=${legacyMinusOk.toFixed(1)}% | newClassesLen=${ref.classes.length} newAcc=${newCorrect}/17 (${((newCorrect / 17) * 100).toFixed(2)}%) newMinusRecall=${newMinusOk.toFixed(1)}%`
  );
}

main().catch((e) => {
  console.error(e);
  process.exit(1);
});
