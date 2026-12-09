// pages/battle/utils/handwriting.js
// Handwriting canvas module with proper lifecycle teardown (no leaked timers or stale references).

const LINE_WIDTH = 8;
let captureTimeoutMs = 550;
const BUFFER = 40;

function setCaptureTimeout(ms) {
  if (Number(ms) >= 300) {
    captureTimeoutMs = Number(ms);
  }
}

let canvas = null;
let canvasWidth = 0;
let canvasHeight = 0;
let context = null;

let lastPoint = null;
let timeoutId = null;
let rightDownCorner = null;
let leftUpCorner = null;
let prevMidPoint = null;
let isDrawing = false;
let hasInk = false;

let onDrawCallback = null;
let onImageCapturedCallback = null;

function clearCaptureTimer() {
  if (timeoutId) {
    clearTimeout(timeoutId);
    timeoutId = null;
  }
}

function resetStrokeBounds() {
  lastPoint = null;
  prevMidPoint = null;
  leftUpCorner = null;
  rightDownCorner = null;
  isDrawing = false;
  hasInk = false;
}

function expandBounds(x, y) {
  if (!leftUpCorner || !rightDownCorner) {
    leftUpCorner = { x, y };
    rightDownCorner = { x, y };
  } else {
    leftUpCorner.x = Math.min(leftUpCorner.x, x);
    leftUpCorner.y = Math.min(leftUpCorner.y, y);
    rightDownCorner.x = Math.max(rightDownCorner.x, x);
    rightDownCorner.y = Math.max(rightDownCorner.y, y);
  }
}

function fillWhiteBackground() {
  if (!context || canvasWidth <= 0 || canvasHeight <= 0) return;
  context.fillStyle = "rgb(255, 255, 255)";
  context.fillRect(0, 0, canvasWidth, canvasHeight);
}

function init(options = {}) {
  clearCaptureTimer();
  resetStrokeBounds();
  onDrawCallback = options.onDraw || null;
  onImageCapturedCallback = options.onImageCaptured || null;

  wx.createSelectorQuery()
    .select("#white-boad")
    .fields({ node: true, size: true })
    .exec((res) => {
      if (res && res[0] && res[0].node) {
        const node = res[0].node;
        node.width = res[0].width;
        node.height = res[0].height;
        canvasWidth = res[0].width;
        canvasHeight = res[0].height;
        canvas = node;
        context = node.getContext("2d");
        fillWhiteBackground();
      } else {
        console.error("Handwriting canvas not found");
      }
    });
}

function handleStart(e) {
  if (!context || !e) return;
  const touch =
    (e.touches && e.touches[0]) ||
    (e.changedTouches && e.changedTouches[0]);
  if (!touch) return;

  clearCaptureTimer();
  isDrawing = true;
  if (onDrawCallback) {
    onDrawCallback(true);
  }
  const startPoint = {
    x: touch.x,
    y: touch.y,
    t: Date.now(),
    w: LINE_WIDTH
  };
  lastPoint = startPoint;
  prevMidPoint = startPoint;
}

function handleMove(e) {
  if (!context || !e || !e.changedTouches || !e.changedTouches.length) {
    return;
  }
  isDrawing = true;
  if (onDrawCallback) {
    onDrawCallback(true);
  }
  clearCaptureTimer();

  const touch = e.changedTouches[0];
  const currPoint = {
    x: touch.x,
    y: touch.y,
    t: Date.now(),
    w: LINE_WIDTH
  };

  if (!lastPoint) {
    lastPoint = currPoint;
    prevMidPoint = currPoint;
    return;
  }

  const midPoint = {
    x: (lastPoint.x + currPoint.x) / 2,
    y: (lastPoint.y + currPoint.y) / 2
  };

  context.beginPath();
  context.strokeStyle = "#000000";
  context.lineCap = "round";
  context.lineJoin = "round";
  context.lineWidth = currPoint.w;
  context.moveTo(prevMidPoint.x, prevMidPoint.y);
  context.quadraticCurveTo(lastPoint.x, lastPoint.y, midPoint.x, midPoint.y);
  context.stroke();

  hasInk = true;
  expandBounds(prevMidPoint.x, prevMidPoint.y);
  expandBounds(lastPoint.x, lastPoint.y);
  expandBounds(midPoint.x, midPoint.y);
  expandBounds(currPoint.x, currPoint.y);

  prevMidPoint = midPoint;
  lastPoint = currPoint;
}

function handleEnd(e) {
  if (!context) {
    isDrawing = false;
    lastPoint = null;
    prevMidPoint = null;
    return;
  }

  if (lastPoint && prevMidPoint) {
    const endTouch =
      (e && e.changedTouches && e.changedTouches[0]) ||
      (e && e.touches && e.touches[0]) ||
      null;
    if (
      endTouch &&
      typeof endTouch.x === "number" &&
      typeof endTouch.y === "number" &&
      Math.hypot(endTouch.x - lastPoint.x, endTouch.y - lastPoint.y) >= 1
    ) {
      context.beginPath();
      context.strokeStyle = "#000000";
      context.lineCap = "round";
      context.lineJoin = "round";
      context.lineWidth = lastPoint.w || LINE_WIDTH;
      context.moveTo(prevMidPoint.x, prevMidPoint.y);
      context.quadraticCurveTo(lastPoint.x, lastPoint.y, endTouch.x, endTouch.y);
      context.stroke();

      hasInk = true;
      expandBounds(prevMidPoint.x, prevMidPoint.y);
      expandBounds(lastPoint.x, lastPoint.y);
      expandBounds(endTouch.x, endTouch.y);
    } else if (Math.hypot(lastPoint.x - prevMidPoint.x, lastPoint.y - prevMidPoint.y) >= 1) {
      context.beginPath();
      context.strokeStyle = "#000000";
      context.lineCap = "round";
      context.lineJoin = "round";
      context.lineWidth = lastPoint.w || LINE_WIDTH;
      context.moveTo(prevMidPoint.x, prevMidPoint.y);
      context.lineTo(lastPoint.x, lastPoint.y);
      context.stroke();

      hasInk = true;
      expandBounds(prevMidPoint.x, prevMidPoint.y);
      expandBounds(lastPoint.x, lastPoint.y);
    }
  }

  isDrawing = false;
  lastPoint = null;
  prevMidPoint = null;

  clearCaptureTimer();
  if (!hasInk) {
    if (onDrawCallback) {
      onDrawCallback(false);
    }
    return;
  }

  timeoutId = setTimeout(() => {
    timeoutId = null;
    if (!context || !canvas) return;

    const capturedImageData = saveCanvas();
    clearCanvas();

    if (capturedImageData && onImageCapturedCallback) {
      onImageCapturedCallback(capturedImageData);
    }
  }, captureTimeoutMs);
}

function clearCanvas() {
  clearCaptureTimer();
  resetStrokeBounds();
  if (onDrawCallback) {
    onDrawCallback(false);
  }
  if (context) {
    context.clearRect(0, 0, canvasWidth, canvasHeight);
    fillWhiteBackground();
  }
}

function saveCanvas() {
  if (!hasInk || !canvas || !context || !leftUpCorner || !rightDownCorner) {
    return null;
  }

  const left = Math.max(0, Math.floor(leftUpCorner.x - BUFFER));
  const top = Math.max(0, Math.floor(leftUpCorner.y - BUFFER));
  const right = Math.min(canvas.width, Math.ceil(rightDownCorner.x + BUFFER));
  const bottom = Math.min(canvas.height, Math.ceil(rightDownCorner.y + BUFFER));
  const width = right - left;
  const height = bottom - top;

  if (width <= 0 || height <= 0) {
    return null;
  }
  return context.getImageData(left, top, width, height);
}

function syncSize() {
  if (isDrawing || hasInk) return;
  if (typeof wx === "undefined" || typeof wx.createSelectorQuery !== "function") return;
  wx.createSelectorQuery()
    .select("#white-boad")
    .fields({ node: true, size: true })
    .exec((res) => {
      if (isDrawing || hasInk) return;
      if (!res || !res[0] || !(res[0].width > 0) || !(res[0].height > 0)) return;
      if (!canvas && res[0].node) {
        canvas = res[0].node;
        context = canvas.getContext("2d");
      }
      if (
        canvas &&
        context &&
        (Math.abs(res[0].width - canvasWidth) >= 2 || Math.abs(res[0].height - canvasHeight) >= 2)
      ) {
        canvas.width = res[0].width;
        canvas.height = res[0].height;
        canvasWidth = res[0].width;
        canvasHeight = res[0].height;
        fillWhiteBackground();
      }
    });
}

function destroy() {
  clearCaptureTimer();
  resetStrokeBounds();
  onDrawCallback = null;
  onImageCapturedCallback = null;
  canvas = null;
  context = null;
  canvasWidth = 0;
  canvasHeight = 0;
}

module.exports = {
  init,
  handleStart,
  handleMove,
  handleEnd,
  clearCanvas,
  syncSize,
  setCaptureTimeout,
  destroy
};
