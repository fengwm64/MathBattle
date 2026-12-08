// utils/model-manager.js
// Manages versioned ONNX handwriting model caching, SHA-256 verification, and label-map alignment.

const api = require("./api.js");
const storage = require("./storage.js");
const inference = require("../pages/battle/utils/inference.js");

function isValidSha256(value) {
  return typeof value === "string" && /^[0-9a-fA-F]{64}$/.test(value.trim());
}

function isValidSize(value) {
  const num = Number(value);
  return Number.isSafeInteger(num) && num > 0;
}

function isModelMetaVerified(meta) {
  return Boolean(
    meta &&
      typeof meta.modelPath === "string" &&
      meta.modelPath.trim() &&
      meta.labelMapVersion === inference.LABEL_MAP_VERSION &&
      isValidSha256(meta.sha256) &&
      isValidSize(meta.sizeBytes)
  );
}

function checkFileValid(fs, filePath, expectedSha256, expectedSize) {
  if (!isValidSha256(expectedSha256) || !isValidSize(expectedSize)) {
    return Promise.resolve(false);
  }
  const normalizedSha = expectedSha256.trim().toLowerCase();
  const normalizedSize = Number(expectedSize);
  return new Promise((resolve) => {
    fs.access({
      path: filePath,
      success: () => {
        if (typeof fs.getFileInfo === "function") {
          fs.getFileInfo({
            filePath,
            digestAlgorithm: "sha256",
            success: (info) => {
              if (!info || info.size !== normalizedSize || !info.digest) {
                resolve(false);
                return;
              }
              resolve(String(info.digest).toLowerCase() === normalizedSha);
            },
            fail: () => resolve(false)
          });
        } else {
          resolve(false);
        }
      },
      fail: () => resolve(false)
    });
  });
}

function safeUnlink(fs, filePath) {
  return new Promise((resolve) => {
    fs.unlink({
      filePath,
      success: () => resolve(),
      fail: () => resolve()
    });
  });
}

function downloadAndSave(fs, url, targetPath, onProgress) {
  return new Promise((resolve, reject) => {
    const task = wx.downloadFile({
      url,
      success: async (res) => {
        if (res.statusCode !== 200) {
          reject(new Error(`模型下载 HTTP 状态异常: ${res.statusCode}`));
          return;
        }
        await safeUnlink(fs, targetPath);
        fs.saveFile({
          tempFilePath: res.tempFilePath,
          filePath: targetPath,
          success: (saved) => resolve(saved.savedFilePath || targetPath),
          fail: (err) => reject(new Error(err.errMsg || "保存模型文件失败"))
        });
      },
      fail: (err) => reject(new Error(err.errMsg || "下载模型文件失败"))
    });
    if (task && typeof task.onProgressUpdate === "function" && typeof onProgress === "function") {
      task.onProgressUpdate((p) => onProgress(p.progress || 0));
    }
  });
}

async function ensureModelReady(onProgress) {
  const latest = await api.getLatestModel();
  if (!latest || !latest.url || !latest.filename || !latest.version) {
    throw new Error("模型清单响应无效");
  }
  if (!latest.labelMapVersion || latest.labelMapVersion !== inference.LABEL_MAP_VERSION) {
    throw new Error(
      `模型标签映射版本不兼容: server=${latest.labelMapVersion || "missing"}, client=${inference.LABEL_MAP_VERSION}`
    );
  }
  if (!isValidSha256(latest.sha256) || !isValidSize(latest.sizeBytes)) {
    throw new Error("模型清单缺少有效的 SHA-256 校验和或文件大小");
  }

  const expectedSha = latest.sha256.trim().toLowerCase();
  const expectedSize = Number(latest.sizeBytes);
  const fs = wx.getFileSystemManager();
  const targetPath = `${wx.env.USER_DATA_PATH}/${latest.filename}`;
  const cached = storage.getModelMeta();
  const metaMatches =
    cached &&
    cached.version === latest.version &&
    typeof cached.sha256 === "string" &&
    cached.sha256.trim().toLowerCase() === expectedSha &&
    Number(cached.sizeBytes) === expectedSize &&
    cached.labelMapVersion === latest.labelMapVersion &&
    cached.filename === latest.filename;

  if (metaMatches) {
    const valid = await checkFileValid(fs, targetPath, expectedSha, expectedSize);
    if (valid) {
      if (typeof onProgress === "function") onProgress(100);
      return { modelPath: targetPath, meta: latest, cached: true };
    }
  }

  if (cached && cached.filename && cached.filename !== latest.filename) {
    await safeUnlink(fs, `${wx.env.USER_DATA_PATH}/${cached.filename}`);
  }

  const savedPath = await downloadAndSave(fs, latest.url, targetPath, onProgress);
  const digestOk = await checkFileValid(fs, savedPath, expectedSha, expectedSize);
  if (!digestOk) {
    await safeUnlink(fs, savedPath);
    storage.clearModelMeta();
    throw new Error("下载的模型校验和(SHA-256)或文件大小不匹配");
  }

  storage.setModelMeta({
    version: latest.version,
    sha256: expectedSha,
    labelMapVersion: latest.labelMapVersion,
    filename: latest.filename,
    sizeBytes: expectedSize,
    modelPath: savedPath
  });

  if (typeof onProgress === "function") onProgress(100);
  return { modelPath: savedPath, meta: latest, cached: false };
}

async function verifyCachedModel() {
  const meta = storage.getModelMeta();
  if (!isModelMetaVerified(meta)) {
    if (meta) {
      storage.clearModelMeta();
    }
    return null;
  }
  const fs = wx.getFileSystemManager();
  const valid = await checkFileValid(fs, meta.modelPath, meta.sha256, meta.sizeBytes);
  if (!valid) {
    storage.clearModelMeta();
    return null;
  }
  return meta.modelPath;
}

module.exports = {
  ensureModelReady,
  verifyCachedModel,
  isModelMetaVerified,
  checkFileValid
};
