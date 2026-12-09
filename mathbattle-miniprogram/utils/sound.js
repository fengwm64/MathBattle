// utils/sound.js
// Lightweight pooled SFX manager using bundled MP3 assets and persisted user mute toggle.

const storage = require("./storage.js");

const SOUND_FILES = {
  tap: "/assets/audio/tap.mp3",
  countdown: "/assets/audio/countdown.mp3",
  go: "/assets/audio/go.mp3",
  correct: "/assets/audio/correct.mp3",
  wrong: "/assets/audio/wrong.mp3",
  oppScore: "/assets/audio/opp-score.mp3",
  win: "/assets/audio/win.mp3",
  lose: "/assets/audio/lose.mp3"
};

const SOUND_VOLUMES = {
  tap: 0.45,
  countdown: 0.72,
  go: 0.85,
  correct: 0.82,
  wrong: 0.78,
  oppScore: 0.68,
  win: 0.88,
  lose: 0.72
};

const ctxPool = Object.create(null);
let audioOptionConfigured = false;

function ensureAudioOption() {
  if (audioOptionConfigured) return;
  audioOptionConfigured = true;
  if (typeof wx !== "undefined" && typeof wx.setInnerAudioOption === "function") {
    try {
      wx.setInnerAudioOption({
        obeyMuteSwitch: true,
        mixWithOther: true
      });
    } catch (e) {
      // Ignore on unsupported runtimes
    }
  }
}

function isEnabled() {
  return storage.getSoundEnabled();
}

function setEnabled(flag) {
  const next = storage.setSoundEnabled(flag);
  if (!next) {
    stopAll();
  }
  return next;
}

function toggle() {
  return setEnabled(!isEnabled());
}

function getOrCreateContext(name) {
  if (ctxPool[name]) {
    return ctxPool[name];
  }
  if (typeof wx === "undefined" || typeof wx.createInnerAudioContext !== "function") {
    return null;
  }
  const src = SOUND_FILES[name];
  if (!src) return null;

  try {
    const ctx = wx.createInnerAudioContext();
    ctx.src = src;
    ctx.volume = SOUND_VOLUMES[name] !== undefined ? SOUND_VOLUMES[name] : 0.8;
    if (typeof ctx.onError === "function") {
      ctx.onError(() => {});
    }
    ctxPool[name] = ctx;
    return ctx;
  } catch (e) {
    return null;
  }
}

function play(name) {
  if (!isEnabled() || !SOUND_FILES[name]) {
    return false;
  }
  ensureAudioOption();
  const ctx = getOrCreateContext(name);
  if (!ctx) {
    return false;
  }
  try {
    if (typeof ctx.stop === "function") {
      ctx.stop();
    }
    if (typeof ctx.seek === "function") {
      ctx.seek(0);
    }
    if (typeof ctx.play === "function") {
      ctx.play();
    }
    return true;
  } catch (e) {
    return false;
  }
}

function stopAll() {
  Object.keys(ctxPool).forEach((name) => {
    const ctx = ctxPool[name];
    if (ctx && typeof ctx.stop === "function") {
      try {
        ctx.stop();
      } catch (e) {
        // Ignore
      }
    }
  });
}

function destroyAll() {
  Object.keys(ctxPool).forEach((name) => {
    const ctx = ctxPool[name];
    if (ctx && typeof ctx.destroy === "function") {
      try {
        ctx.destroy();
      } catch (e) {
        // Ignore
      }
    }
    delete ctxPool[name];
  });
}

module.exports = {
  SOUND_FILES,
  isEnabled,
  setEnabled,
  toggle,
  play,
  stopAll,
  destroyAll
};
