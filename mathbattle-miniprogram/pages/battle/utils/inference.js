// pages/battle/utils/inference.js
// On-device MobileNetV3 17-class handwriting recognition module (refactored for zero hot-path PNG/log overhead).

const battleLogic = require("../../../utils/battle-logic.js");

const modelHeight = 100.0;
const modelWidth = 100.0;
const modelChannel = 3;

const LABEL_MAP_VERSION = "mobilenetv3-17cls-v2";

// Matches best_mobilenet_v3_20250421_val_acc_0.9961.onnx output order (18 logits, indices 0..17).
// CLASSES_17 preserves compatibility with 17-logit sessions.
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
  "/",
  "-"
];

const CLASSES_17 = [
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
const MIN_GAP_WIDTH = 4;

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

function getLabelsForLogits(logits) {
  if (logits && logits.length === 17) {
    return CLASSES_17;
  }
  return classes;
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

function pickBestClass(logits, allowedChars) {
  const labels = getLabelsForLogits(logits);
  const rawIndex = getMaxIndex(logits);
  const rawLabel = labels[rawIndex] || "";
  const rawScore = Number(logits[rawIndex] || 0);

  if (typeof allowedChars === "string" && allowedChars.length > 0) {
    let bestAllowedIdx = -1;
    let bestAllowedScore = -Infinity;
    for (let i = 0; i < logits.length && i < labels.length; i++) {
      const ch = labels[i];
      if (ch && allowedChars.indexOf(ch) !== -1 && logits[i] > bestAllowedScore) {
        bestAllowedScore = logits[i];
        bestAllowedIdx = i;
      }
    }
    if (bestAllowedIdx !== -1) {
      return {
        index: bestAllowedIdx,
        label: labels[bestAllowedIdx] || "",
        score: Number(logits[bestAllowedIdx] || 0),
        rawIndex,
        rawLabel,
        rawScore
      };
    }
  }

  return {
    index: rawIndex,
    label: rawLabel,
    score: rawScore,
    rawIndex,
    rawLabel,
    rawScore
  };
}

function padSingleChar(imageData) {
  if (!imageData || !imageData.width || !imageData.height || !imageData.data) {
    return null;
  }
  const { binaryData, width, height } = hybridBinarize(imageData);
  let minX = width;
  let minY = height;
  let maxX = -1;
  let maxY = -1;
  let darkCount = 0;

  for (let y = 0; y < height; y++) {
    const rowOffset = y * width;
    for (let x = 0; x < width; x++) {
      if (binaryData[rowOffset + x] === 0) {
        darkCount++;
        if (x < minX) minX = x;
        if (x > maxX) maxX = x;
        if (y < minY) minY = y;
        if (y > maxY) maxY = y;
      }
    }
  }

  if (darkCount < 15 || maxX < minX || maxY < minY) {
    return null;
  }

  const tw = maxX - minX + 1;
  const th = maxY - minY + 1;
  const pad = Math.max(48, Math.round(Math.max(tw, th) * 0.35));
  const targetW = tw + pad * 2;
  const targetH = th + pad * 2;
  const out = new Uint8ClampedArray(targetW * targetH * 4);
  out.fill(255);

  const src = imageData.data;
  for (let y = 0; y < th; y++) {
    const sy = minY + y;
    for (let x = 0; x < tw; x++) {
      const sx = minX + x;
      const si = (sy * width + sx) * 4;
      const di = ((pad + y) * targetW + (pad + x)) * 4;
      out[di] = src[si];
      out[di + 1] = src[si + 1];
      out[di + 2] = src[si + 2];
      out[di + 3] = src[si + 3];
    }
  }

  return { width: targetW, height: targetH, data: out };
}

function runInference(imageData, onResult, onError, options) {
  if (!session) {
    onError && onError("推理会话未初始化");
    return;
  }

  const allowedChars = options && typeof options.allowedChars === "string" ? options.allowedChars : "";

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
      const picked = pickBestClass(logits, allowedChars);
      console.log(
        "[Inference] allowed=" +
          (allowedChars || "*") +
          " raw=" +
          picked.rawLabel +
          "(" +
          picked.rawScore.toFixed(2) +
          ") -> " +
          picked.label +
          "(" +
          picked.score.toFixed(2) +
          ")"
      );
      onResult && onResult(picked.label, -1, false);
    })
    .catch((err) => {
      onError && onError("推理失败: " + (err && err.message ? err.message : err));
    });
}

function runInferenceAsync(imageData, options) {
  return new Promise((resolve, reject) => {
    runInference(
      imageData,
      (ch) => resolve(ch),
      (err) => reject(err),
      options
    );
  });
}

/**
 * Pure-JS square white-padding normalizer for segmented character images (Zero offscreen canvas needed).
 */
function padCharToSquare(charImg) {
  const { width, height, data } = charImg;
  const maxDim = Math.max(width, height, 1);
  const margin = Math.max(12, Math.round(maxDim * 0.25));
  const side = maxDim + margin * 2;
  const out = new Uint8ClampedArray(side * side * 4);
  out.fill(255);

  const offsetX = Math.floor((side - width) / 2);
  const offsetY = Math.floor((side - height) / 2);
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      const si = (y * width + x) * 4;
      const di = ((offsetY + y) * side + (offsetX + x)) * 4;
      out[di] = data[si];
      out[di + 1] = data[si + 1];
      out[di + 2] = data[si + 2];
      out[di + 3] = data[si + 3];
    }
  }
  return { width: side, height: side, data: out };
}

async function runMultiCharInference(imageData, onResult, onError, options) {
  if (!session) {
    onError && onError("推理会话未初始化");
    return;
  }

  try {
    const charImages = segmentCharacters(imageData);
    if (charImages.length === 0) {
      onResult && onResult("", -1, false);
      return;
    }

    const results = [];
    for (let i = 0; i < charImages.length; i++) {
      const normImg = padCharToSquare(charImages[i]);
      try {
        const ch = await runInferenceAsync(normImg, options);
        results.push(ch);
      } catch (err) {
        console.error(`字符 ${i + 1} 识别错误:`, err);
      }
    }

    const joined = results.join("");
    console.log("[MultiChar] segmented=" + charImages.length + " -> " + joined);
    onResult && onResult(joined, -1, charImages.length > 1);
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
  const allowedChars = answerSpec && typeof answerSpec.allowedChars === "string" ? answerSpec.allowedChars : "";
  const wrappedResult = (recognizedText, idx, isMulti) => {
    const filtered = battleLogic.filterRecognizedBySpec(recognizedText, answerSpec);
    onResult && onResult(filtered, idx, isMulti);
  };

  if (mode === "SINGLE_CHAR") {
    const padded = padSingleChar(imageData);
    if (!padded) {
      wrappedResult("", -1, false);
      return;
    }
    runInference(padded, wrappedResult, onError, { allowedChars });
  } else {
    runMultiCharInference(imageData, wrappedResult, onError, { allowedChars });
  }
}

module.exports = {
  LABEL_MAP_VERSION,
  classes,
  initInference,
  destroyInference,
  preprocessImage,
  padSingleChar,
  padCharToSquare,
  pickBestClass,
  segmentCharacters,
  runInference,
  runMultiCharInference,
  runSpecInference
};
