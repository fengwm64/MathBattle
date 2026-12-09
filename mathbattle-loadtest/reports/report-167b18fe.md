# MathBattle Load / Stress Test Report

- **Run** `167b18fe` — 2026-12-09T09:27:13.449Z → 2026-12-09T09:28:32.735Z
- **Host** `192.168.211.223` (HTTP :8080, WS :8081/ws)
- **VUs** 30 · **rounds** 3 · **concurrency** 30 · **chaos** true

## Summary

| Metric | Value |
| --- | --- |
| Identity lifecycle | 30/30 passed |
| Practice & errorbook | 90/90 passed |
| Battles total / finished / surrendered / aborted | 90 / 90 / 0 / 0 |
| Answers sent / wrong / retries | 532 / 115 / 115 |
| Chaos probes | 3 ran, 3 ok / 0 fail |
| REST requests / failures | 1230 / 0 |
| WS sent / received / errors | 800 / 2060 / 0 |
| AI-leak invariant violations | 0 |

## REST latency (ms)

| op | count | min | avg | p50 | p95 | p99 | max |
| --- | --- | --- | --- | --- | --- | --- | --- |
| auth.mock-login | 30 | 21.9 | 40.06 | 35.33 | 58.67 | 59.47 | 59.47 |
| auth.refresh | 30 | 6.75 | 15.59 | 14.5 | 29.53 | 29.79 | 29.79 |
| errorbook.delete | 90 | 7.75 | 14.14 | 10.64 | 25.81 | 38.97 | 38.97 |
| errorbook.list | 90 | 4.91 | 9.58 | 7.57 | 19.1 | 22.29 | 22.29 |
| errorbook.stats | 180 | 4.84 | 9.95 | 7.95 | 21.31 | 27.05 | 29.67 |
| game.categories | 120 | 4.14 | 8.82 | 8.21 | 13.22 | 18.24 | 21.24 |
| game.leaderboard | 120 | 18.36 | 62.77 | 31 | 146.94 | 159.5 | 179.48 |
| game.practice.answer | 180 | 4.03 | 9.26 | 8.49 | 15.73 | 22.18 | 23.24 |
| game.practice.check | 90 | 7.57 | 16.96 | 12.78 | 35.64 | 45.51 | 45.51 |
| game.practice.start | 90 | 4.97 | 10.7 | 9.11 | 23.95 | 30.23 | 30.23 |
| model.latest | 30 | 7.18 | 13.21 | 13.47 | 20.34 | 20.4 | 20.4 |
| user.profile.get | 30 | 4.79 | 12.72 | 10.51 | 24.02 | 29.56 | 29.56 |
| user.profile.put | 30 | 14.88 | 24.82 | 23.14 | 42.49 | 48.66 | 48.66 |
| user.stats | 120 | 4.7 | 11.27 | 9.13 | 32.05 | 33.63 | 35.4 |

## Health

- Before: `{"status":"UP"}`
- After:  `{"status":"UP"}`
- Post-storm fresh battle: `{"finished":true,"aborted":false,"battleType":"BOT_PRACTICE","result":{"battleId":"615","runtimeGen":"2","status":"FINISHED","finishReason":"COMPLETED","rated":false,"confirmedAtMs":1796808512671,"winnerId":"11019","p1Score":5,"p2Score":1,"p1RatingDelta":0,"p2RatingDelta":0,"p1UserId":"11019","p2UserId":"0"},"error":null}`

