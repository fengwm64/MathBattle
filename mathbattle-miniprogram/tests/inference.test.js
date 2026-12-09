const test = require("node:test");
const assert = require("node:assert/strict");

const inference = require("../pages/battle/utils/inference.js");
const handwriting = require("../pages/battle/utils/handwriting.js");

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

test("handwriting accumulates bounding box across multiple strokes/digits ('3' then '9') and cancels timer on touchstart", async () => {
  const savedWx = global.wx;
  const capturedRects = [];
  const noop = () => {};
  global.wx = {
    createSelectorQuery: () => ({
      select: () => ({
        fields: () => ({
          exec: (cb) =>
            cb([
              {
                width: 300,
                height: 300,
                node: {
                  width: 300,
                  height: 300,
                  getContext: () => ({
                    fillStyle: "",
                    strokeStyle: "",
                    lineCap: "",
                    lineJoin: "",
                    lineWidth: 1,
                    fillRect: noop,
                    clearRect: noop,
                    beginPath: noop,
                    moveTo: noop,
                    quadraticCurveTo: noop,
                    stroke: noop,
                    getImageData: (left, top, width, height) => {
                      capturedRects.push({ left, top, width, height });
                      return { width, height, data: new Uint8ClampedArray(width * height * 4) };
                    }
                  })
                }
              }
            ])
        })
      })
    })
  };

  try {
    let capturedCount = 0;
    await new Promise((resolve) => {
      handwriting.init({
        onImageCaptured: () => {
          capturedCount += 1;
          resolve();
        }
      });
      handwriting.setCaptureTimeout(300);

      // Digit 1 ('3') at x = 40..90, y = 80..180
      handwriting.handleStart({ touches: [{ x: 40, y: 80 }] });
      handwriting.handleMove({ changedTouches: [{ x: 90, y: 130 }] });
      handwriting.handleMove({ changedTouches: [{ x: 45, y: 180 }] });
      handwriting.handleEnd();

      // Pause 100ms (still < 300ms timeout), then Digit 2 ('9') at x = 140..200, y = 80..180
      setTimeout(() => {
        handwriting.handleStart({ touches: [{ x: 140, y: 80 }] });
        handwriting.handleMove({ changedTouches: [{ x: 200, y: 120 }] });
        handwriting.handleMove({ changedTouches: [{ x: 180, y: 180 }] });
        handwriting.handleEnd();
      }, 100);
    });

    // Give a brief grace window to verify stroke 1 did not trigger a second capture
    await new Promise((r) => setTimeout(r, 80));
    assert.equal(capturedCount, 1);
    assert.equal(capturedRects.length, 1);
    const rect = capturedRects[0];
    assert.ok(rect.left <= 40, `Expected crop left <= 40, got ${rect.left}`);
    assert.ok(rect.left + rect.width >= 200, `Expected crop right >= 200, got ${rect.left + rect.width}`);
    assert.ok(rect.top <= 80, `Expected crop top <= 80, got ${rect.top}`);
    assert.ok(rect.top + rect.height >= 180, `Expected crop bottom >= 180, got ${rect.top + rect.height}`);
  } finally {
    handwriting.destroy();
    handwriting.setCaptureTimeout(550);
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
