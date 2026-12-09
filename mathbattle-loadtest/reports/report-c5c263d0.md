# MathBattle Load / Stress Test Report

- **Run** `c5c263d0` — 2026-12-09T09:12:10.526Z → 2026-12-09T09:13:06.181Z
- **Host** `192.168.211.223` (HTTP :8080, WS :8081/ws)
- **VUs** 6 · **rounds** 1 · **concurrency** 6 · **chaos** true

## Summary

| Metric | Value |
| --- | --- |
| Identity lifecycle | 6/6 passed |
| Practice & errorbook | 6/6 passed |
| Battles total / finished / surrendered / aborted | 6 / 6 / 0 / 0 |
| Answers sent / wrong / retries | 40 / 10 / 10 |
| Chaos probes | 3 ran, 3 ok / 0 fail |
| REST requests / failures | 114 / 0 |
| WS sent / received / errors | 58 / 147 / 0 |
| AI-leak invariant violations | 0 |

## REST latency (ms)

| op | count | min | avg | p50 | p95 | p99 | max |
| --- | --- | --- | --- | --- | --- | --- | --- |
| auth.mock-login | 6 | 24.54 | 30.8 | 31.18 | 33.59 | 33.59 | 33.59 |
| auth.refresh | 6 | 10.15 | 15.81 | 11.33 | 24.77 | 24.77 | 24.77 |
| errorbook.delete | 6 | 9.65 | 14.03 | 12.64 | 18.52 | 18.52 | 18.52 |
| errorbook.list | 6 | 6.9 | 9.66 | 9.85 | 13.35 | 13.35 | 13.35 |
| errorbook.stats | 12 | 6.06 | 9.17 | 9.23 | 12.38 | 12.38 | 12.38 |
| game.categories | 12 | 6.63 | 7.99 | 8.24 | 9.25 | 9.25 | 9.25 |
| game.leaderboard | 12 | 35.34 | 42.72 | 41.72 | 60.5 | 60.5 | 60.5 |
| game.practice.answer | 12 | 5.76 | 8.79 | 9.52 | 10.26 | 10.26 | 10.26 |
| game.practice.check | 6 | 10.86 | 15.53 | 15.07 | 18.07 | 18.07 | 18.07 |
| game.practice.start | 6 | 6.39 | 8.82 | 8.71 | 10.09 | 10.09 | 10.09 |
| model.latest | 6 | 6.32 | 7.68 | 6.93 | 10.21 | 10.21 | 10.21 |
| user.profile.get | 6 | 4.31 | 7.25 | 6.91 | 9.27 | 9.27 | 9.27 |
| user.profile.put | 6 | 11.46 | 13.09 | 12.69 | 14.77 | 14.77 | 14.77 |
| user.stats | 12 | 5.33 | 8.74 | 8.62 | 11.04 | 11.04 | 11.04 |

## Health

- Before: `{"status":"UP"}`
- After:  `{"status":"UP"}`
- Post-storm fresh battle: `{"finished":true,"aborted":false,"battleType":"BOT_PRACTICE","result":{"battleId":"501","runtimeGen":"2","status":"FINISHED","finishReason":"COMPLETED","rated":false,"confirmedAtMs":1796807586161,"winnerId":"10926","p1Score":5,"p2Score":1,"p1RatingDelta":0,"p2RatingDelta":0,"p1UserId":"10926","p2UserId":"0"},"error":null}`

