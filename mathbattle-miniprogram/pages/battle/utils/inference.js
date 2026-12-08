// pages/battle/utils/inference.js
// On-device MobileNetV3 17-class handwriting recognition module (refactored for zero hot-path PNG/log overhead).

const battleLogic = require("../../../utils/battle-logic.js");

const modelHeight = 100.0;
const modelWidth = 100.0;
const modelChannel = 3;

const LABEL_MAP_VERSION = "mobilenetv3-17cls-v2";

// Matches source/mobileNet/2_train.ipynb ImageFolder class order (17 classes, indices 0..16).
// Index 16 is '-' ('sub'); legacy index 16 duplicated '/'.
const classes = [
  "0",
  "1",
  "2",
  "3",
  "4",
  "5",
  "6",
  "7",
  "8",
  "9",
  "+",
  "/",
  "=",
  ">",
  "<",
  "*",
  "-"
];

let session = null;
let loadedModelPath = null;
let sessionReady = false;
let pendingCallbacks = [];

const THRESHOLD = 128;
const MIN_CHAR_WIDTH = 4; // Allow thin vertical strokes such as '1'
const MIN_GAP_WIDTH = 6;

function initInference(modelPathOrOnSuccess, onSuccessMaybe, onErrorMaybe) {
  let modelPath = `${wx.env.USER_DATA_PATH}/best_mobilenet_v3.onnx`;
  let onSuccess = onSuccessMaybe;
  let onError = onErrorMaybe;

  if (typeof modelPathOrOnSuccess === "function") {
    onSuccess = modelPathOrOnSuccess;
    onError = onSuccessMaybe;
  } else if (typeof modelPathOrOnSuccess === "string" && modelPathOrOnSuccess) {
    modelPath = modelPathOrOnSuccess;
  }

  if (session && loadedModelPath === modelPath) {
    if (sessionReady) {
      if (onSuccess) onSuccess();
    } else if (onSuccess) {
      pendingCallbacks.push({ onSuccess, onError });
    }
    return;
  }

  if (session && loadedModelPath !== modelPath) {
    destroyInference();
  }

  loadedModelPath = modelPath;
  sessionReady = false;
  pendingCallbacks = [];
  if (onSuccess || onError) {
    pendingCallbacks.push({ onSuccess, onError });
  }

  session = wx.createInferenceSession({
    model: modelPath,
    precisionLevel: 3,
    allowNPU: true,
    allowQuantize: true
  });

  session.onError((error) => {
    console.error("推理会话发生错误:", error);
    const cbs = pendingCallbacks.splice(0);
    cbs.forEach((cb) => cb.onError && cb.onError(error));
  });

  session.onLoad(() => {
    sessionReady = true;
    const cbs = pendingCallbacks.splice(0);
    cbs.forEach((cb) => cb.onSuccess && cb.onSuccess());
  });
}

function destroyInference() {
  pendingCallbacks = [];
  sessionReady = false;
  loadedModelPath = null;
  if (session) {
    try {
      if (typeof session.destroy === "function") {
        session.destroy();
      }
    } catch (e) {
      console.warn("销毁推理会话失败:", e);
    }
    session = null;
  }
}

/**
 * Converts RGBA ImageData to normalized NCHW Float32Array without PNG Base64 serialization overhead.
 */
function preprocessImage(imageData) {
  return new Promise((resolve) => {
    const origData = new Uint8Array(
      imageData.data.buffer,
      imageData.data.byteOffset || 0,
      imageData.data.byteLength
    );
    const dstInput = new Float32Array(modelChannel * modelHeight * modelWidth);

    const hRatio = imageData.height / modelHeight;
    const wRatio = imageData.width / modelWidth;
    const maxY = imageData.height - 1;
    const maxX = imageData.width - 1;
    const origHStride = imageData.width * 4;

    const mean = [0.5, 0.5, 0.5];
    const reverseDiv = [2.0, 2.0, 2.0];
    const ratio = 1 / 255.0;
    const normalizedDiv = [
      ratio * reverseDiv[0],
      ratio * reverseDiv[1],
      ratio * reverseDiv[2]
    ];
    const normalizedMean = [
      mean[0] * reverseDiv[0],
      mean[1] * reverseDiv[1],
      mean[2] * reverseDiv[2]
    ];

    let idx = 0;
    for (let c = 0; c < modelChannel; c++) {
      const divC = normalizedDiv[c];
      const meanC = normalizedMean[c];
      for (let h = 0; h < modelHeight; h++) {
        const origH = Math.min(maxY, Math.round(h * hRatio));
        const origHOffset = origH * origHStride;
        for (let w = 0; w < modelWidth; w++) {
          const origW = Math.min(maxX, Math.round(w * wRatio));
          const origPixelIndex = origHOffset + origW * 4;
          const alpha = origData[origPixelIndex + 3] / 255.0;
          const rawChannel = origData[origPixelIndex + c];
          const pixelValue =
            alpha < 1.0 ? Math.round(rawChannel * alpha + 255 * (1 - alpha)) : rawChannel;
          dstInput[idx++] = pixelValue * divC - meanC;
        }
      }
    }

    resolve(dstInput);
  });
}

function hybridBinarize(imageData) {
  const { data, width, height } = imageData;
  const bin = new Uint8Array(width * height);
  for (let i = 0, idx = 0; i < data.length; i += 4, idx++) {
    const a = data[i + 3] / 255;
    const r = a < 1 ? Math.round(data[i] * a + 255 * (1 - a)) : data[i];
    const g = a < 1 ? Math.round(data[i + 1] * a + 255 * (1 - a)) : data[i + 1];
    const b = a < 1 ? Math.round(data[i + 2] * a + 255 * (1 - a)) : data[i + 2];
    const gray = 0.3 * r + 0.59 * g + 0.11 * b;
    bin[idx] = gray < THRESHOLD ? 0 : 255;
  }
  return { binaryData: bin, width, height };
}

function calculateHorizontalProjection(binaryData, width, height) {
  const projection = new Array(width).fill(0);
  for (let x = 0; x < width; x++) {
    for (let y = 0; y < height; y++) {
      if (binaryData[y * width + x] === 0) {
        projection[x]++;
      }
    }
  }
  return projection;
}

function findCharacterBoundaries(projection, width) {
  const boundaries = [];
  let inCharacter = false;
  let startX = 0;

  for (let x = 0; x < width; x++) {
    if (!inCharacter && projection[x] > 0) {
      inCharacter = true;
      startX = x;
    } else if (inCharacter && projection[x] === 0) {
      let isGap = true;
      for (let i = 1; i < MIN_GAP_WIDTH && x + i < width; i++) {
        if (projection[x + i] > 0) {
          isGap = false;
          break;
        }
      }
      if (isGap) {
        const charWidth = x - startX;
        if (charWidth >= MIN_CHAR_WIDTH) {
          boundaries.push([startX, x - 1]);
        }
        inCharacter = false;
        x += MIN_GAP_WIDTH - 1;
      }
    }
  }

  if (inCharacter) {
    const lastCharWidth = width - startX;
    if (lastCharWidth >= MIN_CHAR_WIDTH) {
      boundaries.push([startX, width - 1]);
    }
  }
  return boundaries;
}

function cutImageByBoundaries(imageData, boundaries, binaryData) {
  const origW = imageData.width;
  const origH = imageData.height;
  const origRGBA = imageData.data;
  const results = [];

  for (const [sx, ex] of boundaries) {
    const w = ex - sx + 1;
    const vProj = new Uint32Array(origH);
    for (let y = 0; y < origH; y++) {
      let cnt = 0;
      for (let x = sx; x <= ex; x++) {
        if (binaryData[y * origW + x] === 0) cnt++;
      }
      vProj[y] = cnt;
    }

    let sy = 0;
    let ey = origH - 1;
    while (sy < origH && vProj[sy] === 0) sy++;
    while (ey >= 0 && vProj[ey] === 0) ey--;
    if (ey - sy + 1 < 1) {
      sy = 0;
      ey = origH - 1;
    }

    const h = ey - sy + 1;
    const charRGBA = new Uint8ClampedArray(w * h * 4);
    for (let y = 0; y < h; y++) {
      for (let x = 0; x < w; x++) {
        const oi = ((sy + y) * origW + (sx + x)) * 4;
        const ni = (y * w + x) * 4;
        charRGBA[ni] = origRGBA[oi];
        charRGBA[ni + 1] = origRGBA[oi + 1];
        charRGBA[ni + 2] = origRGBA[oi + 2];
        charRGBA[ni + 3] = origRGBA[oi + 3];
      }
    }
    results.push({ width: w, height: h, data: charRGBA });
  }
  return results;
}

function segmentCharacters(imageData) {
  const { binaryData, width, height } = hybridBinarize(imageData);
  const hProj = calculateHorizontalProjection(binaryData, width, height);
  const boundaries = findCharacterBoundaries(hProj, width);
  return cutImageByBoundaries(imageData, boundaries, binaryData);
}

function getMaxIndex(array) {
  let maxIndex = 0;
  for (let i = 1; i < array.length; i++) {
    if (array[i] > array[maxIndex]) {
      maxIndex = i;
    }
  }
  return maxIndex;
}

function runInference(imageData, onResult, onError) {
  if (!session) {
    onError && onError("推理会话未初始化");
    return;
  }

  preprocessImage(imageData)
    .then((processedData) => {
      const xInput = {
        shape: [1, modelChannel, modelHeight, modelWidth],
        data: processedData.buffer,
        type: "float32"
      };
      return session.run({ input: xInput });
    })
    .then((result) => {
      const logits = new Float32Array(result.output.data);
      const maxIndex = getMaxIndex(logits);
      const recognizedChar = classes[maxIndex] || "";
      onResult && onResult(recognizedChar, -1, false);
    })
    .catch((err) => {
      onError && onError("推理失败: " + (err && err.message ? err.message : err));
    });
}

function runInferenceAsync(imageData) {
  return new Promise((resolve, reject) => {
    runInference(
      imageData,
      (ch) => resolve(ch),
      (err) => reject(err)
    );
  });
}

async function runMultiCharInference(imageData, onResult, onError) {
  if (!session) {
    onError && onError("推理会话未初始化");
    return;
  }

  try {
    const charImages = segmentCharacters(imageData);
    if (charImages.length === 0) {
      runInference(imageData, onResult, onError);
      return;
    }

    const results = [];
    for (let i = 0; i < charImages.length; i++) {
      const charImg = charImages[i];
      const normSize = 250;
      const canvas = wx.createOffscreenCanvas({
        type: "2d",
        width: normSize,
        height: normSize
      });
      const ctx = canvas.getContext("2d");
      ctx.fillStyle = "#FFFFFF";
      ctx.fillRect(0, 0, normSize, normSize);

      if (charImg.width <= normSize && charImg.height <= normSize) {
        const imgData = ctx.createImageData(charImg.width, charImg.height);
        imgData.data.set(charImg.data);
        const drawX = Math.floor((normSize - charImg.width) / 2);
        const drawY = Math.floor((normSize - charImg.height) / 2);
        ctx.putImageData(imgData, drawX, drawY);
      } else {
        const tmpCanvas = wx.createOffscreenCanvas({
          type: "2d",
          width: charImg.width,
          height: charImg.height
        });
        const tmpCtx = tmpCanvas.getContext("2d");
        const imgData = tmpCtx.createImageData(charImg.width, charImg.height);
        imgData.data.set(charImg.data);
        tmpCtx.putImageData(imgData, 0, 0);
        const scale = Math.min(200 / charImg.width, 200 / charImg.height);
        const dw = Math.max(1, Math.round(charImg.width * scale));
        const dh = Math.max(1, Math.round(charImg.height * scale));
        const dx = Math.floor((normSize - dw) / 2);
        const dy = Math.floor((normSize - dh) / 2);
        ctx.drawImage(tmpCanvas, dx, dy, dw, dh);
      }

      const normImg = ctx.getImageData(0, 0, normSize, normSize);
      try {
        const ch = await runInferenceAsync(normImg);
        results.push(ch);
      } catch (err) {
        console.error(`字符 ${i + 1} 识别错误:`, err);
      }
    }

    onResult && onResult(results.join(""), -1, charImages.length > 1);
  } catch (err) {
    onError && onError("多字符处理错误: " + (err && err.message ? err.message : err));
  }
}

/**
 * Dispatches inference purely by server-provided AnswerSpec (zero solution/length leakage).
 */
function runSpecInference(imageData, answerSpec, onResult, onError) {
  if (!session) {
    onError && onError("推理会话未初始化");
    return;
  }

  const mode = battleLogic.decideInferenceMode(answerSpec);
  const wrappedResult = (recognizedText, idx, isMulti) => {
    const filtered = battleLogic.filterRecognizedBySpec(recognizedText, answerSpec);
    onResult && onResult(filtered, idx, isMulti);
  };

  if (mode === "SINGLE_CHAR") {
    runInference(imageData, wrappedResult, onError);
  } else {
    runMultiCharInference(imageData, wrappedResult, onError);
  }
}

module.exports = {
  LABEL_MAP_VERSION,
  classes,
  initInference,
  destroyInference,
  preprocessImage,
  segmentCharacters,
  runInference,
  runMultiCharInference,
  runSpecInference
};
