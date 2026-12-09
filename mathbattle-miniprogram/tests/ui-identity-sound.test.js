const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");

const ROOT = path.resolve(__dirname, "..");

test("avatar utility provides 8 valid mascot presets, deterministic fallback, and random nicknames", () => {
  const avatar = require("../utils/avatar.js");
  assert.equal(avatar.PRESET_AVATARS.length, 8);

  for (let i = 0; i < avatar.PRESET_AVATARS.length; i++) {
    const item = avatar.PRESET_AVATARS[i];
    assert.equal(item.key, `preset:avatar-${i + 1}`);
    const diskPath = path.join(ROOT, item.url.slice(1));
    assert.ok(fs.existsSync(diskPath), `Missing preset avatar ${diskPath}`);
    assert.ok(fs.statSync(diskPath).size > 1000, `Preset avatar too small: ${diskPath}`);
    assert.equal(avatar.resolveAvatarUrl(item.key, 1), item.url);
    assert.equal(avatar.extractPresetKeyFromUrl(item.url), item.key);
  }

  assert.equal(avatar.resolveAvatarUrl("https://cdn.example.com/a.png", 99), "https://cdn.example.com/a.png");
  assert.equal(avatar.resolveAvatarUrl("wxfile://tmp_123.png", 99), "wxfile://tmp_123.png");

  const emptyA = avatar.resolveAvatarUrl("", 42);
  const emptyB = avatar.resolveAvatarUrl("/assets/user-avatar.png", 42);
  assert.equal(emptyA, emptyB);
  assert.ok(emptyA.startsWith("/assets/avatars/avatar-"));

  for (let i = 0; i < 20; i++) {
    const picked = avatar.pickRandomPresetAvatar("preset:avatar-3");
    assert.notEqual(picked.key, "preset:avatar-3");
    const nick = avatar.generateRandomNickname("星光小狐");
    assert.notEqual(nick, "星光小狐");
    assert.ok(nick.length >= 2 && nick.length <= 20);
    assert.ok(!nick.includes("AI"));
    assert.ok(!nick.includes("口算选手"));
    assert.ok(!nick.includes("小小数学家"));
  }
});

test("sound utility bundles all 8 MP3 SFX, defaults enabled, persists mute toggle, and handles headless wx", () => {
  const originalWx = global.wx;
  const storagePath = require.resolve("../utils/storage.js");
  const soundPath = require.resolve("../utils/sound.js");

  const memStore = Object.create(null);
  const createdContexts = [];
  let audioOptionCalls = 0;

  global.wx = {
    getStorageSync: (k) => (Object.prototype.hasOwnProperty.call(memStore, k) ? memStore[k] : ""),
    setStorageSync: (k, v) => {
      memStore[k] = v;
    },
    removeStorageSync: (k) => {
      delete memStore[k];
    },
    setInnerAudioOption: () => {
      audioOptionCalls += 1;
    },
    createInnerAudioContext: () => {
      const ctx = {
        src: "",
        volume: 1,
        playCount: 0,
        stopCount: 0,
        seekCalls: [],
        destroyed: false,
        onError: () => {},
        play() {
          this.playCount += 1;
        },
        stop() {
          this.stopCount += 1;
        },
        seek(t) {
          this.seekCalls.push(t);
        },
        destroy() {
          this.destroyed = true;
        }
      };
      createdContexts.push(ctx);
      return ctx;
    }
  };

  try {
    delete require.cache[storagePath];
    delete require.cache[soundPath];
    const sound = require("../utils/sound.js");

    const keys = Object.keys(sound.SOUND_FILES);
    assert.deepEqual(keys.sort(), [
      "correct",
      "countdown",
      "go",
      "lose",
      "oppScore",
      "tap",
      "win",
      "wrong"
    ]);
    for (const k of keys) {
      const diskPath = path.join(ROOT, sound.SOUND_FILES[k].slice(1));
      assert.ok(fs.existsSync(diskPath), `Missing audio asset ${diskPath}`);
      assert.ok(fs.statSync(diskPath).size > 500, `Audio asset unexpectedly small: ${diskPath}`);
    }

    assert.equal(sound.isEnabled(), true);
    assert.equal(sound.play("correct"), true);
    assert.equal(audioOptionCalls, 1);
    assert.equal(createdContexts.length, 1);
    assert.equal(createdContexts[0].src, "/assets/audio/correct.mp3");
    assert.equal(createdContexts[0].playCount, 1);

    // Repeating same cue reuses pooled context
    assert.equal(sound.play("correct"), true);
    assert.equal(createdContexts.length, 1);
    assert.equal(createdContexts[0].playCount, 2);

    // Muting stops active audio and skips future playback
    assert.equal(sound.toggle(), false);
    assert.equal(sound.isEnabled(), false);
    assert.equal(sound.play("win"), false);
    assert.equal(createdContexts.length, 1);

    // Unmuting restores playback
    assert.equal(sound.toggle(), true);
    assert.equal(sound.play("win"), true);
    assert.equal(createdContexts.length, 2);
    assert.equal(createdContexts[1].playCount, 1);

    sound.destroyAll();
    assert.equal(createdContexts[0].destroyed, true);
    assert.equal(createdContexts[1].destroyed, true);

    // Headless wx undefined should be a safe no-op
    global.wx = undefined;
    assert.equal(sound.isEnabled(), true);
    assert.equal(sound.play("tap"), false);
  } finally {
    delete require.cache[storagePath];
    delete require.cache[soundPath];
    if (originalWx === undefined) {
      delete global.wx;
    } else {
      global.wx = originalWx;
    }
  }
});

test("result page uses app.api.getProfile, UI pages reference SVG icons cleanly, and raw emojis are removed", () => {
  const resultJs = fs.readFileSync(path.join(ROOT, "pages", "result", "result.js"), "utf8");
  assert.ok(resultJs.includes("app.api.getProfile"), "result.js must call app.api.getProfile");
  assert.ok(!resultJs.includes("app.api.getUserProfile"), "result.js must not call nonexistent app.api.getUserProfile");
  assert.ok(!resultJs.includes("/assets/icons/") || resultJs.includes(".svg"), "result.js icons should use SVG");

  const pages = ["home", "battle", "result", "errorbook", "myinfo", "loading"];
  const rawEmoji = ["🏆", "⚔️", "👑", "🔥", "⚡", "⚠️", "🎯", "🤝", "⏸️", "📚", "🏠", "📝"];
  for (const p of pages) {
    const wxml = fs.readFileSync(path.join(ROOT, "pages", p, `${p}.wxml`), "utf8");
    for (const em of rawEmoji) {
      assert.ok(!wxml.includes(em), `Legacy emoji '${em}' left in pages/${p}/${p}.wxml`);
    }
    assert.ok(!/\/assets\/icons\/[A-Za-z0-9_-]+\.png/.test(wxml), `Unexpected raster icon in pages/${p}/${p}.wxml`);
  }
});
