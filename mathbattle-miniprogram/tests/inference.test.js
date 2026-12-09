const test = require("node:test");
const assert = require("node:assert/strict");

const inference = require("../pages/battle/utils/inference.js");

function makeBlankImage(width, height) {
  const data = new Uint8ClampedArray(width * height * 4);
  data.fill(255);
  return { width, height, data };
}

function drawBlackRect(img, x0, y0, w, h) {
  for (let y = y0; y < y0 + h; y++) {
    for (let x = x0; x < x0 + w; x++) {
      const idx = (y * img.width + x) * 4;
      img.data[idx] = 0;
      img.data[idx + 1] = 0;
      img.data[idx + 2] = 0;
      img.data[idx + 3] = 255;
    }
  }
}

test("17-class label map matches MobileNetV3 training order", () => {
  assert.equal(inference.LABEL_MAP_VERSION, "mobilenetv3-17cls-v2");
  assert.equal(inference.classes.length, 17);
  assert.equal(inference.classes[11], "/");
  assert.equal(inference.classes[16], "-");
  assert.deepEqual(inference.classes, [
    "0", "1", "2", "3", "4", "5", "6", "7", "8", "9",
    "+", "/", "=", ">", "<", "*", "-"
  ]);
});

test("preprocessImage runs without imageDataToBase64 and normalizes to [-1, 1]", async () => {
  assert.equal(inference.imageDataToBase64, undefined);
  const img = makeBlankImage(20, 20);
  drawBlackRect(img, 5, 5, 6, 6);
  const tensor = await inference.preprocessImage(img);
  assert.ok(tensor instanceof Float32Array);
  assert.equal(tensor.length, 3 * 100 * 100);
  let hasDark = false;
  let hasLight = false;
  for (let i = 0; i < tensor.length; i++) {
    assert.ok(tensor[i] >= -1.01 && tensor[i] <= 1.01);
    if (tensor[i] < -0.5) hasDark = true;
    if (tensor[i] > 0.5) hasLight = true;
  }
  assert.ok(hasDark && hasLight);
});

test("segmentCharacters detects thin digit '1' separated from '2'", () => {
  const img = makeBlankImage(60, 40);
  drawBlackRect(img, 6, 8, 4, 24); // thin vertical '1' (width=4px)
  drawBlackRect(img, 20, 8, 12, 24); // wider '2' (gap=10px >= MIN_GAP_WIDTH=6)
  const chars = inference.segmentCharacters(img);
  assert.equal(chars.length, 2);
  assert.equal(chars[0].width, 4);
  assert.equal(chars[1].width, 12);
});

test("padCharToSquare and runMultiCharInference recognize multi-digit sequences without offscreen canvas", async () => {
  const img = makeBlankImage(64, 40);
  drawBlackRect(img, 6, 8, 6, 24);
  drawBlackRect(img, 22, 8, 12, 24);

  const chars = inference.segmentCharacters(img);
  assert.equal(chars.length, 2);
  const sq0 = inference.padCharToSquare(chars[0]);
  assert.equal(sq0.width, sq0.height);
  assert.ok(sq0.width >= 30);
  assert.equal(sq0.data[0], 255); // White padding border

  const savedWx = global.wx;
  let runCall = 0;
  let onLoadCb = null;
  global.wx = {
    env: { USER_DATA_PATH: "/mock" },
    createInferenceSession: () => ({
      onError: () => {},
      onLoad: (cb) => { onLoadCb = cb; },
      run: async () => {
        runCall += 1;
        const out = new Float32Array(17);
        // classes[1] = "1", classes[2] = "2"
        out[runCall === 1 ? 1 : 2] = 10.0;
        return { output: { data: out.buffer } };
      },
      destroy: () => {}
    })
  };
  try {
    inference.destroyInference();
    await new Promise((resolve) => {
      inference.initInference("/mock/model-multi.onnx", resolve);
      onLoadCb();
    });
    const recognized = await new Promise((resolve, reject) => {
      inference.runMultiCharInference(
        img,
        (text, _idx, isMulti) => resolve({ text, isMulti }),
        reject
      );
    });
    assert.equal(recognized.text, "12");
    assert.equal(recognized.isMulti, true);
    inference.destroyInference();
  } finally {
    global.wx = savedWx;
  }
});

test("initInference is idempotent per modelPath and destroyInference releases native session", () => {
  let createdCount = 0;
  let destroyedCount = 0;
  let onLoadCb = null;
  global.wx = {
    env: { USER_DATA_PATH: "/mock" },
    createInferenceSession: () => {
      createdCount += 1;
      return {
        onError: () => {},
        onLoad: (cb) => {
          onLoadCb = cb;
        },
        destroy: () => {
          destroyedCount += 1;
        }
      };
    }
  };

  let readyCalls = 0;
  inference.destroyInference();
  inference.initInference("/mock/model-v2.onnx", () => {
    readyCalls += 1;
  });
  assert.equal(createdCount, 1);
  onLoadCb();
  assert.equal(readyCalls, 1);

  // Calling again with same path reuses existing ready session immediately
  inference.initInference("/mock/model-v2.onnx", () => {
    readyCalls += 1;
  });
  assert.equal(createdCount, 1);
  assert.equal(readyCalls, 2);

  inference.destroyInference();
  assert.equal(destroyedCount, 1);
});
