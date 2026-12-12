<p align="center">
  <img src="branding/mathbattle-avatar-1024.png" width="112" alt="MathBattle logo" />
</p>

<h1 align="center">MathBattle · 口算 PK</h1>

<p align="center">
  微信小程序 + Java 后端的高并发实时口算对战平台<br/>
  4 秒匹配、手写作答、实时排位，后端按「线上游戏」的标准处理并发、一致性与作弊问题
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

MathBattle 是我本科时期「小猿搜题 · 口算 PK」的完整重构版。

原版是 Python 单体后端 + 微信小程序：业务能跑通，但同步阻塞、没有限流、判题完全信任客户端、密钥硬编码在源码里。这次保留小程序的产品形态和端侧手写识别，把后端整体重写为 Java 21，并围绕实时对战真正难的地方重新设计：

- 两个玩家同时在线，房间、匹配票据、断线重连必须严格一致；
- 高并发下不能重复开局、重复结算、跨局串分；
- 客户端不可信，答案、题号、操作顺序都要服务端校验；
- 出问题要能定位，而不是靠翻日志猜。

> 一句话：这是一个能讲清楚「为什么这样设计」的口算对战后端，而不只是一个 CRUD 项目。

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

### 一致性：房间状态只有一个真相

- `BattleRoomFsm` 用纯 Java 实现状态机，非法状态迁移在领域层直接拒绝；
- Redis 侧所有写入都通过 Lua 脚本做 CAS，且必须携带匹配阶段签发的 **租约令牌**，过期 Leader 无法复活旧状态；
- 建房采用 **MySQL-first**：先落库、再写 Redis 票据，避免双写脑裂；孤儿房间必须先在 Lua 内证明「票据不存在 + 租约已失效」才允许回收。

### 防作弊：客户端说的不算

- 答案由服务端生成与判定，题目下发不携带答案，题号必须严格单调递增；
- 每次作答带 `actionId`，重复提交幂等、不重复计分；越界题号直接返回 `STALE_QUESTION_INDEX`；
- 结算只发生一次，分数、胜场、Glicko-2 更新全部在权威侧完成。

### 高并发：长连接与短请求分开扛

- Netty WebSocket 网关独立进程，虚拟线程 + 有界串行 mailbox，保证单房间命令有序；
- 1 秒滑动窗口限流、8KB 帧长上限、心跳租约，防止慢客户端拖垮网关；
- REST 与 WS 共享 Lettuce 连接池与 16 个原子 Lua 脚本，避免每请求新建连接。

### 可恢复：断线重连不丢局

- 会话带 **代际（incarnation）** 与 session fencing，旧连接、旧 token 无法操作新对局；
- `MATCH_FOUND` 只是提示，客户端必须用 `GET /api/v1/battle/active` 做权威对账；
- 结算事件经 **Transactional Outbox → Kafka** 至少一次投递，榜单/遥测投影幂等消费。

### 端侧推理：模型也要可信

- 模型下载后校验 SHA-256、文件字节数与 `labelMapVersion`，入局前再从磁盘复核一次；
- NCHW 预处理去掉离屏 PNG/Base64 中转，`1000 × 280×280` 预处理从 `358.81 ms` 降到 `98.26 ms`（约 **3.65×**）。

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

用微信开发者工具导入 `mathbattle-miniprogram/`，把 [config.js](mathbattle-miniprogram/utils/config.js) 里的 `apiBaseUrl` / `wsUrl` 改成手机可达的地址。

本地没有配置微信 `AppSecret` 时，后端开启 `AUTH_DEV_MOCK_ENABLED=true`，小程序会自动降级到 `/api/v1/auth/mock-login`，可直接联调。

### 3. 可选：AI 陪练与压测

```bash
# 5 个 AI 陪练机器人（走真实 REST + WS 协议）
API_BASE_URL=http://127.0.0.1:8080 \
WS_URL=ws://127.0.0.1:8081/ws \
BOT_COUNT=5 \
node mathbattle-bots/index.js

# 端到端模拟用户压测（含断线重连、幂等重放、投降、匹配取消等混沌探针）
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
| 后端单测 + Live 基础设施/交错/WS 集成 | **35 / 35 通过** |
| 小程序离线回归 + 静态审计 | **37 / 37 通过**（43 项用例，6 项 Live E2E 按开关跳过） |
| 小程序 ↔ 后端 Live E2E | **6 / 6 通过** |
| 端到端模拟用户压测 | **30 VU × 3 轮 + 混沌探针全部通过** |
| 领域引擎纯 CPU | 出题 **595,249 q/s**、判题 **4,050,683 ops/s**、状态机 **72,631 局/s** |
| 实时接口与长连接 | 32 线程 REST 达 **9,776 req/s**（P50 2.6 ms）；5,000 WS 连接 + 10,000 心跳 100% 成功 |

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
├── mathbattle-loadtest/        端到端模拟用户压测 / 混沌探针
├── branding/                   品牌头像与视觉资产
└── .github/workflows/          CI 与 Tag 自动发版
```

## 已知限制

- 当前按单机部署验证，压测环境为局域网；继续放大并发时，排行榜接口（30 VU 下 p99 约 160 ms）需要补 Redis 缓存或定时快照。
- AI 陪练是规则驱动的机器人，不是大模型。
- 小程序需手动配置后端地址；正式发布前要替换为 HTTPS/WSS 域名。

## 关于

个人学习与求职展示项目。原版 Python 代码保留在本地 `source/`，不随仓库发布。

如果这个项目对你有帮助，欢迎 star 或提 issue。
