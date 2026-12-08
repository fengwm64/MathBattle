// pages/battle/utils/scratchpad.js
// Fullscreen scratchpad canvas helper with clean teardown.

const LINE_WIDTH_PEN = 5;
const LINE_WIDTH_ERASER = 20;
const PEN_COLOR = "#000000";
const ERASER_COLOR = "#fafafa";

let canvas = null;
let canvasWidth = 0;
let canvasHeight = 0;
let context = null;

let lastPoint = null;
let isDrawing = false;
let currentTool = "pen";

function init() {
  lastPoint = null;
  isDrawing = false;
  currentTool = "pen";
}

function drawGrid() {
  if (!context) return;
  context.clearRect(0, 0, canvasWidth, canvasHeight);
  context.fillStyle = ERASER_COLOR;
  context.fillRect(0, 0, canvasWidth, canvasHeight);
  context.strokeStyle = "#eeeeee";
  context.lineWidth = 1;

  for (let y = 0; y <= canvasHeight; y += 20) {
    context.beginPath();
    context.moveTo(0, y);
    context.lineTo(canvasWidth, y);
    context.stroke();
  }
  for (let x = 0; x <= canvasWidth; x += 20) {
    context.beginPath();
    context.moveTo(x, 0);
    context.lineTo(x, canvasHeight);
    context.stroke();
  }
}

function initCanvas() {
  wx.createSelectorQuery()
    .select("#scratchpad-canvas")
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
        drawGrid();
      } else {
        console.error("草稿纸画布未找到");
      }
    });
}

function setTool(tool) {
  if (tool === "pen" || tool === "eraser") {
    currentTool = tool;
  }
}

function handleStart(e) {
  if (!e || !e.touches || !e.touches.length) return;
  isDrawing = true;
  const touch = e.touches[0];
  lastPoint = { x: touch.x, y: touch.y };
}

function handleMove(e) {
  if (!isDrawing || !context || !lastPoint || !e || !e.touches || !e.touches.length) {
    return;
  }
  const touch = e.touches[0];
  const currPoint = { x: touch.x, y: touch.y };

  context.lineWidth = currentTool === "pen" ? LINE_WIDTH_PEN : LINE_WIDTH_ERASER;
  context.strokeStyle = currentTool === "pen" ? PEN_COLOR : ERASER_COLOR;
  context.lineCap = "round";
  context.lineJoin = "round";
  context.globalCompositeOperation = "source-over";

  context.beginPath();
  context.moveTo(lastPoint.x, lastPoint.y);
  context.lineTo(currPoint.x, currPoint.y);
  context.stroke();

  lastPoint = currPoint;
}

function handleEnd() {
  isDrawing = false;
  lastPoint = null;
}

function clearCanvas() {
  if (!context) return;
  drawGrid();
}

function destroy() {
  isDrawing = false;
  lastPoint = null;
  canvas = null;
  context = null;
  canvasWidth = 0;
  canvasHeight = 0;
}

module.exports = {
  init,
  initCanvas,
  setTool,
  handleStart,
  handleMove,
  handleEnd,
  clearCanvas,
  destroy
};
