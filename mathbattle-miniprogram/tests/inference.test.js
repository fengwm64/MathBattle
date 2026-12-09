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

test("18-output ONNX label map matches MobileNetV3 production output order", () => {
  assert.equal(inference.LABEL_MAP_VERSION, "mobilenetv3-17cls-v2");
  assert.equal(inference.classes.length, 18);
  assert.equal(inference.classes[11], "/");
  assert.equal(inference.classes[12], "=");
  assert.equal(inference.classes[16], "/");
  assert.equal(inference.classes[17], "-");
  assert.deepEqual(inference.classes, [
    "0", "1", "2", "3", "4", "5", "6", "7", "8", "9",
    "+", "/", "=", ">", "<", "*", "/", "-"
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
                    lineTo: noop,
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
  global.wx = undefined;
});

test("padSingleChar returns null for blank images and symmetrically pads near-edge '=' ink", () => {
  const blank = makeBlankImage(80, 60);
  assert.equal(inference.padSingleChar(blank), null);

  // Near-top edge '=' with two horizontal bars (40px wide, y=2..4 and y=14..16)
  const nearTop = makeBlankImage(120, 60);
  drawBlackRect(nearTop, 30, 2, 40, 4);
  drawBlackRect(nearTop, 30, 14, 40, 4);
  const padded = inference.padSingleChar(nearTop);
  assert.ok(padded);
  // Symmetric padding around tight 40x16 box => pad = Math.max(48, Math.round(40 * 0.35)) = 48
  assert.equal(padded.width, 40 + 48 * 2);
  assert.equal(padded.height, 16 + 48 * 2);
  // Top border row is pure white (no edge clipping)
  assert.equal(padded.data[0], 255);
  assert.equal(padded.data[1], 255);
  assert.equal(padded.data[2], 255);
});

test("runSpecInference with RELATION allowedChars='><=' picks '=' over higher non-allowed logits and rejects blank", async () => {
  const savedWx = global.wx;
  let onLoadCb = null;
  let runCalls = 0;
  global.wx = {
    env: { USER_DATA_PATH: "/mock" },
    createInferenceSession: () => ({
      onError: () => {},
      onLoad: (cb) => { onLoadCb = cb; },
      run: async () => {
        runCalls += 1;
        const out = new Float32Array(18);
        if (runCalls === 1) {
          out[17] = 10.5; // '-' highest globally
          out[12] = 7.2;  // '=' highest among '><='
          out[13] = -2.0; // '>'
          out[14] = -1.5; // '<'
        } else if (runCalls === 2) {
          out[11] = 8.1;  // '/' highest globally
          out[12] = 5.5;  // '=' highest among '><='
        } else {
          out[5] = 6.4;   // '5' highest globally
          out[12] = 1.8;  // '=' highest among '><='
        }
        return { output: { data: out.buffer } };
      },
      destroy: () => {}
    })
  };

  try {
    inference.destroyInference();
    await new Promise((resolve) => {
      inference.initInference("/mock/model-rel.onnx", resolve);
      onLoadCb();
    });

    const relSpec = { format: "RELATION", inputHint: "SINGLE_CHAR", allowedChars: "><=" };
    const eqImg = makeBlankImage(120, 80);
    drawBlackRect(eqImg, 25, 25, 60, 5);
    drawBlackRect(eqImg, 25, 45, 60, 5);

    for (let attempt = 0; attempt < 3; attempt++) {
      const res = await new Promise((resolve, reject) => {
        inference.runSpecInference(eqImg, relSpec, (txt) => resolve(txt), reject);
      });
      assert.equal(res, "=");
    }

    const blankImg = makeBlankImage(80, 60);
    const blankRes = await new Promise((resolve, reject) => {
      inference.runSpecInference(blankImg, relSpec, (txt) => resolve(txt), reject);
    });
    assert.equal(blankRes, "");
    assert.equal(runCalls, 3);
  } finally {
    inference.destroyInference();
    global.wx = savedWx;
  }
});

test("runSpecInference with INTEGER allowedChars='0123456789' picks '12' even when unconstrained top-1 for '1' is '='", async () => {
  const savedWx = global.wx;
  let onLoadCb = null;
  let callIdx = 0;
  global.wx = {
    env: { USER_DATA_PATH: "/mock" },
    createInferenceSession: () => ({
      onError: () => {},
      onLoad: (cb) => { onLoadCb = cb; },
      run: async () => {
        callIdx += 1;
        const out = new Float32Array(18);
        if (callIdx === 1) {
          out[12] = 9.0; // '=' highest globally
          out[1] = 6.5;  // '1' highest among digits
        } else {
          out[2] = 9.5;  // '2'
        }
        return { output: { data: out.buffer } };
      },
      destroy: () => {}
    })
  };

  try {
    inference.destroyInference();
    await new Promise((resolve) => {
      inference.initInference("/mock/model-int.onnx", resolve);
      onLoadCb();
    });

    const img = makeBlankImage(80, 40);
    drawBlackRect(img, 8, 8, 6, 24);
    drawBlackRect(img, 26, 8, 14, 24);
    const intSpec = { format: "INTEGER", allowedChars: "0123456789", maxLength: 4 };

    const recognized = await new Promise((resolve, reject) => {
      inference.runSpecInference(img, intSpec, (txt) => resolve(txt), reject);
    });
    assert.equal(recognized, "12");
  } finally {
    inference.destroyInference();
    global.wx = savedWx;
  }
});

test("handwriting flushes final straight segment on fast stroke, ignores bare tap, and syncSize skips mid-stroke", async () => {
  const savedWx = global.wx;
  let selectorWidth = 300;
  let selectorHeight = 220;
  const lineToCalls = [];
  const noop = () => {};
  const node = {
    width: 0,
    height: 0,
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
      lineTo: (x, y) => lineToCalls.push({ x, y }),
      quadraticCurveTo: noop,
      stroke: noop,
      getImageData: (left, top, width, height) => ({
        left,
        top,
        width,
        height,
        data: new Uint8ClampedArray(width * height * 4).fill(255)
      })
    })
  };

  global.wx = {
    createSelectorQuery: () => ({
      select: () => ({
        fields: () => ({
          exec: (cb) => cb([{ width: selectorWidth, height: selectorHeight, node }])
        })
      })
    })
  };

  try {
    const captured = [];
    handwriting.init({
      onImageCaptured: (img) => captured.push(img)
    });
    handwriting.setCaptureTimeout(300);

    // 1. Bare tap (zero movement) must NOT schedule capture
    handwriting.handleStart({ touches: [{ x: 100, y: 100 }] });
    handwriting.handleEnd({ changedTouches: [{ x: 100, y: 100 }] });
    await new Promise((r) => setTimeout(r, 340));
    assert.equal(captured.length, 0);

    // 2. Fast 1-move straight horizontal stroke must flush final half via lineTo(lastPoint)
    handwriting.handleStart({ touches: [{ x: 50, y: 110 }] });
    handwriting.handleMove({ changedTouches: [{ x: 210, y: 110 }] });

    // Mid-stroke syncSize must NOT wipe/resize active canvas
    selectorHeight = 320;
    handwriting.syncSize();
    assert.equal(node.height, 220);

    handwriting.handleEnd();
    assert.equal(lineToCalls.length, 1);
    assert.deepEqual(lineToCalls[0], { x: 210, y: 110 });

    await new Promise((r) => setTimeout(r, 340));
    assert.equal(captured.length, 1);
    assert.ok(captured[0].left <= 50);
    assert.ok(captured[0].left + captured[0].width >= 210);

    // 3. Idle after capture: syncSize updates canvas backing store to match new layout height
    handwriting.syncSize();
    assert.equal(node.height, 320);
  } finally {
    handwriting.destroy();
    handwriting.setCaptureTimeout(550);
    global.wx = savedWx;
  }
});
