// utils/config.js
// Centralized configuration for MathBattle WeChat Mini Program.
// Switch apiBaseUrl / wsUrl to HTTPS / WSS production gateway domains before release.

module.exports = {
  // Local Spring Boot REST API + Netty WebSocket Gateway endpoints
  apiBaseUrl: "http://127.0.0.1:8080",
  wsUrl: "ws://127.0.0.1:8081/ws",

  // Enable /api/v1/auth/mock-login fallback when WeChat devtools runs without backend appsecret
  enableDevMockFallback: true,

  // Capabilities declared to the authoritative server during WS AUTH & practice/start
  capabilities: ["HANDWRITING_17"],

  // WebSocket presence keepalive interval (server lease is 30s; heartbeat every 10s)
  heartbeatIntervalMs: 10000,

  // Optional audio feedback URLs (disabled by default until uploaded to RustFS audio bucket)
  audioEnabled: false,
  audioUrls: {
    correct: "",
    wrong: ""
  }
};
