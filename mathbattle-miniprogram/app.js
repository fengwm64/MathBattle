// app.js
const config = require("./utils/config.js");
const storage = require("./utils/storage.js");
const api = require("./utils/api.js");
const wsClient = require("./utils/ws-client.js");
const modelManager = require("./utils/model-manager.js");
const avatar = require("./utils/avatar.js");
const sound = require("./utils/sound.js");

App({
  globalData: {
    userProfile: null,
    userInfoUpdated: false,
    activeRoomSnapshot: null,
    practiceBundle: null,
    lastFinishedBattleId: null
  },

  config,
  storage,
  api,
  wsClient,
  modelManager,
  avatar,
  sound,

  onLaunch() {
    const cachedProfile = storage.getUserProfile();
    if (cachedProfile) {
      this.globalData.userProfile = cachedProfile;
    }
  }
});
