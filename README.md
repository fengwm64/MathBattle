<p align="center">
  <img src="branding/mathbattle-avatar-1024.png" width="112" alt="MathBattle logo" />
</p>

<h1 align="center">MathBattle · 口算 PK</h1>

<p align="center">
  微信小程序 + Java 后端的高并发实时口算对战平台<br/>
  4 秒匹配、手写作答、实时排位<br/>
  重点在后端：状态一致性、判题公平与断线恢复
</p>

<p align="center">
  <img alt="Java 21" src="https://img.shields.io/badge/Java-21-orange?style=flat-square" />
  <img alt="Spring Boot 3.4.3" src="https://img.shields.io/badge/Spring%20Boot-3.4.3-6DB33F?style=flat-square" />
  <img alt="Netty 4.1" src="https://img.shields.io/badge/Netty-4.1-4B8BBE?style=flat-square" />
  <img alt="MySQL 8" src="https://img.shields.io/badge/MySQL-8.0-4479A1?style=flat-square" />
  <img alt="Redis 7" src="https://img.shields.io/badge/Redis-7-DC382D?style=flat-square" />
  <img alt="Kafka" src="https://img.shields.io/badge/Kafka-3.x-231F20?style=flat-square" />
  <img alt="WeChat Mini Program" src="https://img.shields.io/badge/WeChat-Mini%20Program-07C160?style=flat-square" />
</p>

---

## 这是什么

MathBattle 复刻了「小猿搜题 · 口算 PK」的玩法：微信小程序负责手写作答与端侧推理，Java 后端负责高并发匹配、实时对战与权威判题。

目标是做一个快节奏、可信赖的实时口算对战平台。所以后端不能只做增删改查，而要真正处理实时对战里最难的部分：

- 两个玩家同时在线，房间状态、匹配票据和断线重连都不能出错；
- 高并发下不能重复开局、重复结算、跨局串分；
- 客户端不可信，答案、题号、操作顺序都要服务端校验；
- 出问题要能定位，而不是靠翻日志猜。

> 简单说：两个人在线做口算，难的是让每一局都算得准、判得公平，断线了还能接回来。

## 玩家看到的功能

| 功能 | 说明 |
| :--- | :--- |
| **实时排位 PK** | 4 秒快速匹配，匹配不到自动进入 AI 陪练；Glicko-2 评分、段位与排行榜 |
| **手写作答** | 小程序端 `wx.createInferenceSession` 本地跑 MobileNetV3，识别数字/符号，笔迹不上传 |
| **键盘作答** | 模型加载失败时自动隐藏手写区、切换纯键盘模式，不阻塞对局 |
| **专项练习** | 33 种小学口算题型，按年级与难度组合出题 |
| **错题本** | 答错自动收录，支持重练与移除 |
| **个人主页** | 战绩、胜率、段位、排名 |

## 后端设计亮点

### 一致性：房间状态只认服务端

- 房间状态由纯 Java 的 `BattleRoomFsm` 管理，非法迁移在领域层就被拒绝；
- Redis 的每次写入都是 Lua CAS，并带上匹配阶段签发的 **租约令牌**，过期的 Leader 改不动新状态；
- 建房先写 MySQL 再写 Redis 票据，避免两边不一致；清理无人认领的房间前，必须用 Lua 证明「票据不存在且租约已失效」，不靠超时猜。

### 防作弊：客户端说的不算

- 题目和答案都由服务端生成，下发题目时不带答案，题号必须严格递增；
- 每次作答带 `actionId`，重复提交不会重复计分，越界题号直接拒绝；
- 结算只发生一次，分数、胜场和 Glicko-2 更新都在服务端完成。

### 高并发：长连接和短请求分开处理

- WebSocket 网关独立进程，每个房间的命令进有界队列串行执行，避免同一局并发乱序；
- 1 秒滑动窗口限流、8KB 帧长上限、心跳租约，防止慢客户端拖垮网关；
- REST 与 WS 共用 Lettuce 连接池和 16 个原子 Lua 脚本，不为每个请求新建连接。

### 可恢复：断线重连不丢局

- 每个会话有代际号（incarnation）和 session fencing，旧连接、旧 token 无法操作新对局；
- `MATCH_FOUND` 只是提示，客户端还要用 `GET /api/v1/battle/active` 和服务端对一次状态；
- 结算事件通过 Transactional Outbox 写入 Kafka，至少投递一次，消费端做幂等。

### 端侧推理：模型文件也要校验

- 模型下载后校验 SHA-256、文件大小和标签版本，进对局前再从磁盘复核一次；
- 预处理直接走 NCHW，去掉离屏 PNG/Base64 中转，1000 次 280×280 预处理从 358.81 ms 降到 98.26 ms（约 **3.65×**）。

## 想读代码，从这里开始

| 想看什么 | 入口 |
| :--- | :--- |
| 对战状态机与规则 | [BattleRoomFsm.java](mathbattle-server/mathbattle-domain/src/main/java/com/mathbattle/domain/battle/BattleRoomFsm.java) |
| 匹配、租约与建房 | [MatchmakingCoordinatorService.java](mathbattle-server/mathbattle-infra/src/main/java/com/mathbattle/infra/battle/MatchmakingCoordinatorService.java) |
| Redis 原子脚本（16 个） | [lua/](mathbattle-server/mathbattle-infra/src/main/resources/lua) |
| 小程序端侧推理 | [inference.js](mathbattle-miniprogram/pages/battle/utils/inference.js) |
| WebSocket 网关 | [mathbattle-ws-gateway/](mathbattle-server/mathbattle-ws-gateway) |

## 架构一览

```mermaid
flowchart LR
    MP["微信小程序<br/>Skyline + 端侧 ONNX 推理"]
    APP["mathbattle-app<br/>Spring Boot 3.4 REST API"]
    GW["mathbattle-ws-gateway<br/>Netty 4.1 WebSocket"]
    DOM["mathbattle-domain<br/>纯 Java 领域核心"]
    INF["mathbattle-infra<br/>MyBatis-Plus / Redis / Kafka / S3"]

    MP -->|HTTPS :8080| APP
    MP <-->|WebSocket :8081| GW
    APP --> DOM
    APP --> INF
    GW --> DOM
    INF --> DOM
    INF --> MYSQL[(MySQL 8)]
    INF --> REDIS[(Redis 7 + Lua)]
    INF --> KAFKA[(Kafka)]
    INF --> S3[(RustFS / S3)]
    KAFKA --> PROJ[榜单与遥测投影]
```

五个模块严格单向依赖，`mathbattle-domain` 不依赖任何框架，CI 会检查依赖边界是否被破坏。

## 技术栈

| 层 | 选型 |
| :--- | :--- |
| 语言与框架 | Java 21、Spring Boot 3.4.3、Netty 4.1 |
| 数据 | MySQL 8（MyBatis-Plus + Flyway）、Redis 7（Lettuce + Lua） |
| 消息与存储 | Apache Kafka、RustFS（S3 兼容，预签名直传） |
| 观测 | Micrometer、Spring Actuator、结构化日志 |
| 小程序 | 原生 WXML/WXSS/JS、Skyline 渲染、`wx.createInferenceSession`、MobileNetV3 |
| 工程 | Maven 多模块、GitHub Actions、Docker 多阶段构建 |

## 快速开始

### 0. 准备环境

JDK 21、Maven 3.9+、Node.js 22+，以及 MySQL 8、Redis 7、Kafka、S3 兼容存储（RustFS / MinIO）。

```bash
cp .env.example .env
# 编辑 .env：MYSQL_*、REDIS_*、KAFKA_BOOTSTRAP_SERVERS、S3_*、JWT_SECRET（至少 32 字节）
```

### 1. 启动后端

```bash
cd mathbattle-server

# 单元测试（Live 集成测试需 RUN_LIVE_TESTS=true）
mvn -B test

# 打包并启动（HTTP :8080 / WebSocket :8081）
mvn -B -pl mathbattle-app -am package -DskipTests
set -a && source ../.env && set +a
java -jar mathbattle-app/target/mathbattle-app-1.0.0-SNAPSHOT.jar
```

启动后可访问：

- 健康检查 `http://127.0.0.1:8080/actuator/health`
- Swagger UI `http://127.0.0.1:8080/swagger-ui.html`
- 对战指标 `http://127.0.0.1:8080/actuator/battlemetrics`
- WebSocket `ws://127.0.0.1:8081/ws`

### 2. 运行小程序

用微信开发者工具导入 `mathbattle-miniprogram/`，把 [config.js](mathbattle-miniprogram/utils/config.js) 里的 `apiBaseUrl` / `wsUrl` 改成手机能访问的地址。

本地没有配置微信 `AppSecret` 时，后端开启 `AUTH_DEV_MOCK_ENABLED=true`，小程序会自动降级到 `/api/v1/auth/mock-login`，可直接联调。

### 3. 可选：AI 陪练与压测

```bash
# 5 个 AI 陪练机器人（走真实 REST + WS 协议）
API_BASE_URL=http://127.0.0.1:8080 \
WS_URL=ws://127.0.0.1:8081/ws \
BOT_COUNT=5 \
node mathbattle-bots/index.js

# 端到端模拟用户压测（含断线重连、重复提交、投降、取消匹配等异常场景）
node mathbattle-loadtest/runner.js --stage stress --host 127.0.0.1 --chaos
```

压测会在 `mathbattle-loadtest/reports/` 下生成 JSON 与 Markdown 报告，包含 P50/P95/P99 延迟与场景通过率。

### 4. Docker 部署

```bash
docker build -t mathbattle-server:latest .
docker run -d --name mathbattle-server \
  --env-file .env \
  -p 8080:8080 -p 8081:8081 \
  mathbattle-server:latest
```

镜像为多阶段构建，非 root 用户运行，内置 `/actuator/health` 健康检查。

## 测试与实测

| 验证项 | 结果 |
| :--- | :--- |
| 后端单测 + Live 集成（MySQL / Redis / Kafka / RustFS / WS） | **35 / 35 通过** |
| 小程序离线回归 + 静态审计 | **37 / 37 通过**（43 项用例，6 项 Live E2E 按开关跳过） |
| 小程序 ↔ 后端 Live E2E | **6 / 6 通过** |
| 端到端模拟用户压测 | **30 个模拟用户 × 3 轮，含断线、重放、投降等异常场景，全部通过** |
| 领域引擎 CPU 基准 | 出题 **595,249 q/s**、判题 **4,050,683 ops/s**、状态机 **72,631 局/s** |
| 实时接口与长连接 | 32 并发下 REST 达 **9,776 req/s**（P50 2.6 ms）；5,000 条 WS 连接 + 10,000 次心跳 100% 成功 |

复现命令：

```bash
RUN_LIVE_TESTS=true mvn -B test                                  # 后端全量
node --test mathbattle-miniprogram/tests/*.test.js               # 小程序离线
RUN_LIVE_E2E=true node --test mathbattle-miniprogram/tests/live-e2e-joint.test.js
```

## 目录结构

```text
MathBattle/
├── mathbattle-server/          Java 21 多模块后端
│   ├── mathbattle-domain/      领域模型、状态机、出题引擎、Glicko-2（零框架依赖）
│   ├── mathbattle-protocol/    REST DTO / WS 信封 / 事件契约
│   ├── mathbattle-infra/       MySQL、Redis Lua、Kafka Outbox、S3、Flyway
│   ├── mathbattle-ws-gateway/  Netty WebSocket 网关
│   └── mathbattle-app/         Spring Boot API、WS 上下行路由、Actuator
├── mathbattle-miniprogram/     微信小程序（页面、端侧推理、WS 客户端、测试）
├── mathbattle-bots/            Node.js AI 陪练机器人
├── mathbattle-loadtest/        端到端模拟用户压测与异常场景测试
├── branding/                   品牌头像与视觉资产
└── .github/workflows/          CI 与 Tag 自动发版
```

## 已知限制

- 目前只在单机环境验证过，压测走的是局域网；并发继续放大时，排行榜接口（30 个并发用户下 p99 约 160 ms）需要加 Redis 缓存或定时快照。
- AI 陪练是规则驱动的机器人，不是大模型。
- 小程序需手动配置后端地址；正式发布前要替换为 HTTPS/WSS 域名。

## 关于

个人学习与求职展示项目，非商业产品。
