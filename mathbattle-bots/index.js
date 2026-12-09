'use strict';

const { BotAgent, BOT_CONFIGS } = require('./bot-agent.js');

function readConfig() {
  const apiBaseUrl = process.env.API_BASE_URL || 'http://127.0.0.1:8080';
  const wsUrl = process.env.WS_URL || 'ws://127.0.0.1:8081/ws';
  const parsedCount = parseInt(process.env.BOT_COUNT || '5', 10);
  const botCount = Math.max(1, Math.min(BOT_CONFIGS.length, Number.isFinite(parsedCount) ? parsedCount : 5));
  return { apiBaseUrl, wsUrl, botCount };
}

function main() {
  const { apiBaseUrl, wsUrl, botCount } = readConfig();
  const agents = BOT_CONFIGS.slice(0, botCount).map(
    (bot) => new BotAgent({ ...bot, apiBaseUrl, wsUrl })
  );

  console.log(
    `[MathBattle bots] starting ${agents.length} AI opponent(s) -> ` +
    `${apiBaseUrl} / ${wsUrl}`
  );

  for (const agent of agents) {
    agent.start();
  }

  let shuttingDown = false;
  const shutdown = (signal) => {
    if (shuttingDown) return;
    shuttingDown = true;
    console.log(`[MathBattle bots] received ${signal}, shutting down...`);
    for (const agent of agents) agent.stop();
    setTimeout(() => process.exit(0), 200);
  };

  process.on('SIGINT', () => shutdown('SIGINT'));
  process.on('SIGTERM', () => shutdown('SIGTERM'));
}

main();
