# MathBattle（口算 PK）

面向微信小程序与高并发实时对战场景重构的 **MathBattle（口算 PK）** 平台，包含基于 **Java 21 + Spring Boot 3.4.3 + Netty 4.1 + MySQL 8.0 + Redis 7 Lua + Kafka + RustFS** 的六边形架构后端，以及适配端侧 **MobileNetV3 ONNX（17 类）** 手写数字/符号识别的微信小程序客户端。

---

## 1. 核心特性与架构总览

- **六边形单向无环（DAG）五模块后端（[`mathbattle-server/`](mathbattle-server/pom.xml)）**：
  - `mathbattle-domain`：纯 Java 21 领域核心（`BattleRoomFsm`、`ExactMath`、33 种小学口算题型配方、`AnswerSpec` / `AnswerJudge`、`MatchmakingMatcher`、连续时间 `Glicko2Calculator`、应用用例与端口），**零外部框架编译依赖**。
  - `mathbattle-protocol`：版本化 REST DTO、WS 信封与事件契约，64 位 Snowflake ID 全链路字符串序列化防 JS 精度丢失。
  - `mathbattle-infra`：MyBatis-Plus + Flyway（`V1__init_schema.sql` 12 张核心表 + `V2__seed_catalog.sql`）、Lettuce 共享连接多路复用、16 个原子 Redis Lua 脚本、Transactional Outbox + Kafka 榜单/遥测投影、RustFS S3 预签名 GET/PUT 对象存储与 Micrometer 指标。
  - `mathbattle-ws-gateway`：基于 Netty 4.1.118 的独立 WebSocket 网关（`/ws`）、虚拟线程 `BoundedSerialMailbox`、1s 滑动窗口限流 `InboundRateLimiter`、8KB 帧长检查，仅依赖 `domain`、`protocol`、`netty-all` 与 `slf4j-api`。
  - `mathbattle-app`：Spring Boot 3.4.3 REST API、WS 上下行分发路由、OpenAPI 3 与 Actuator 观测端点。
- **微信小程序端（[`mathbattle-miniprogram/`](mathbattle-miniprogram/app.js)）**：
  - 统一鉴权与单飞 401 刷新重试（`utils/api.js`）；SHA-256 + 文件字节数 + `mobilenetv3-17cls-v2` 严格模型校验与入局前磁盘核验（`utils/model-manager.js`）。
  - Netty WebSocket 心跳保活、指数退避断线重连、代际/会话失效自动重认证与 `MATCH_FOUND` ↔ `/api/v1/battle/active` 双重状态核对（`utils/ws-client.js`）。
  - 端侧 `MobileNetV3` NCHW 预处理（去除离屏 PNG/Base64 与投影日志开销）、细竖画 `'1'`（`MIN_CHAR_WIDTH=4`）分割与基于 `AnswerSpec` 的零泄漏前端推理调度（`pages/battle/utils/inference.js`）。

---

## 2. 仓库目录与工程文档

```text
MathBattle/
├── .github/workflows/
│   ├── ci.yml                              # push/PR 自动运行后端单测、DAG 门禁、前端审计及 Docker 构建校验
│   └── release.yml                         # 推送 v* Tag 后全量校验、构建推送 GHCR 镜像并自动发布 Release
├── Dockerfile                              # 多阶段构建（Maven JDK 21 编译 -> Temurin 21 JRE Alpine 非 root 运行）
├── .dockerignore
├── .env.example                            # 环境变量模板（MySQL / Redis / Kafka / RustFS / JWT / WeChat）
├── mathbattle-server/                      # Java 21 多模块 Maven 工程（domain / protocol / infra / ws-gateway / app）
├── mathbattle-miniprogram/                 # 微信小程序重构端源码及自动化测试套件
├── mathbattle-bots/                        # Node.js AI 陪练机器人（常驻 5 名对手，走真实 WS 协议）
├── mathbattle-loadtest/                    # 零外部依赖的端到端模拟用户压测与混沌探针套件
└── branding/                               # 小程序品牌头像与视觉资产
```

---

## 3. 实测验证与量化表现摘要

以下数据均来自最终打包与自动化测试工具实测：

| 验证维度 | 实测指标 |
| :--- | :--- |
| **后端测试（`RUN_LIVE_TESTS=true mvn test`）** | **35 / 35 通过**（含 MySQL / Redis / Kafka / RustFS / WS 强制交错 A–D） |
| **前端门禁（`node --test`）** | 离线回归与静态审计 **37 / 37 通过**（43 项用例，6 项 Live E2E 按开关跳过）；直连 Live FE↔BE 联合 E2E **6 / 6 通过** |
| **领域引擎纯 CPU 吞吐** | 33 模式出题门禁 **595,249 q/s**（0 答案长度泄漏）；`AnswerJudge` **4,050,683 ops/s**；`BattleRoomFsm` **72,631 局/s**；`Glicko2Calculator` **3,895,351 updates/s** |
| **实时 REST / WS 并发压测** | 32 虚拟线程 `/game/categories` 达 **9,776.5 req/s**（P50 `2.60 ms`），16,000 次练习发题 **0** 答案泄漏；**5,000** WS 长连接 + **10,000** 心跳 **100%** 成功；**50** 并发排位赛 + **20** 并发断线重连 `100%` 收敛 |
| **前端推理预处理优化** | `1,000 × 280×280` 预处理耗时由 `358.81 ms` 降至 **`98.26 ms`**（**3.65×** 加速，零热路径日志垃圾），细竖画 `'1'` 与减号 `'-'` 召回率达 **100%** |

---

## 4. 本地开发与测试

### 4.1 环境准备

1. 安装 **JDK 21**、**Maven 3.9+**、**Node.js 22+**；准备 **MySQL 8.0**、**Redis 7.x**、**Apache Kafka** 与兼容 S3 Path-Style 的 **RustFS / MinIO**。
2. 复制环境变量模板并填写实参：

```bash
cp .env.example .env
# 编辑 .env：填写 MYSQL_*、REDIS_*、KAFKA_BOOTSTRAP_SERVERS、S3_* 与 32+ 字节 JWT_SECRET
```

### 4.2 后端编译、测试与启动

```bash
set -a && source .env && set +a

# 离线单元测试（20 个纯领域与网关用例；live 用例需 RUN_LIVE_TESTS=true）
cd mathbattle-server
mvn -B test

# 全量单元测试 + Live 基础设施/交错/Kafka/WS 集成测试（35/35）
RUN_LIVE_TESTS=true mvn test

# 打包 Fat JAR 并启动（HTTP :8080 / Netty WS :8081）
mvn -B -pl mathbattle-app -am package -DskipTests
java -Xms512m -Xmx1g -jar mathbattle-app/target/mathbattle-app-1.0.0-SNAPSHOT.jar
```

- 健康检查：`http://127.0.0.1:8080/actuator/health`
- 压测指标：`http://127.0.0.1:8080/actuator/battlemetrics`
- OpenAPI / Swagger UI：`http://127.0.0.1:8080/swagger-ui.html`
- WebSocket 入口：`ws://127.0.0.1:8081/ws`

### 4.3 小程序端测试与微信开发者工具联调

```bash
# 运行前端离线单元测试与静态/回归门禁（37 项通过，6 项 Live E2E 默认跳过）
node --test mathbattle-miniprogram/tests/*.test.js

# 启动后端且设置 AUTH_DEV_MOCK_ENABLED=true HTTP_PORT=8080 WS_PORT=8081 后运行 Live FE<->BE E2E（6/6）
RUN_LIVE_E2E=true node --test mathbattle-miniprogram/tests/live-e2e-joint.test.js
```

使用**微信开发者工具**或 **`miniprogram-ci` CLI（无需安装开发者工具 GUI）** 对 `mathbattle-miniprogram/` 进行真机扫码预览或联调；详见真机联调前确认 `utils/config.js` 的后端 HTTP/WS 地址为手机可达的局域网或 HTTPS/WSS 域名。

---

## 5. Docker 构建、远程构建机测试与运行

项目根目录 [`Dockerfile`](Dockerfile) 采用多阶段构建（`maven:3.9.9-eclipse-temurin-21-alpine` → `eclipse-temurin:21-jre-alpine`），以非 root 用户 `mathbattle` 运行，内置 `/actuator/health` `HEALTHCHECK`。

```bash
# 若使用远端 Docker Engine 构建服务（无需本机安装 Docker 服务端）：
export DOCKER_HOST=tcp://192.168.211.223:2375
docker build -t mathbattle-server:latest .
# 可选：国内构建环境可传入 Maven 镜像加速依赖下载：
# docker build --build-arg MAVEN_MIRROR_URL=https://maven.aliyun.com/repository/public -t mathbattle-server:latest .

# 启动容器（生产/联调环境通过 --env-file 注入配置）
docker run -d --name mathbattle-server \
  --env-file .env \
  -p 8080:8080 -p 8081:8081 \
  ghcr.io/fengwm64/mathbattle:latest
```

---

## 6. GitHub Actions CI/CD 与自动发版

- **持续集成（[`.github/workflows/ci.yml`](.github/workflows/ci.yml)）**：在推送或 PR 至 `main` 时自动执行：
  1. `backend-ci`：Java 21 `mvn -B test`、DAG 模块编译边界检查（保证 `mathbattle-domain` 零外部依赖、`mathbattle-ws-gateway` 零 Spring/Infra/Micrometer 泄漏）与 `mathbattle-app` 打包；
  2. `frontend-ci`：Node 22 运行小程序端自动化测试与静态审计；
  3. `docker-build-check`：校验 `linux/amd64` 镜像多阶段构建是否可通过。
- **Tag 自动发版（[`.github/workflows/release.yml`](.github/workflows/release.yml)）**：推送 `v*` 标签后自动执行全量校验、构建推送多标签 `ghcr.io/fengwm64/mathbattle` Docker 镜像（`semver` / `latest` / `sha`）并创建 GitHub Release（附带 Fat JAR、小程序源码包及 SHA-256 校验文件）：

```bash
git tag -a v1.0.0 -m "Release v1.0.0"
git push origin v1.0.0
```
