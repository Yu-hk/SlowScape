# 慢境 SlowScape

一个沉浸式的慢节奏视频漫游平台。游客可以先看精选风景，登录后收藏、评论或生成自己的风景。观看默认停留在当前场景，可选择 30／60 秒慢漫游。

## 技术栈

| 层 | 技术 |
|----|------|
| 后端 | Spring Boot 3.x (Maven 单模块) · `com.slowscape` · PostgreSQL + pgvector |
| 前端 | 原生 HTML / CSS / JavaScript（无构建步骤，静态托管） |
| 设计 | 自然主义 UI (Biophilic) + Calm 式克制 · 图标库 lucide |

## 目录结构

```
SlowScape/
├── backend/                 # Spring Boot 后端
│   ├── src/main/java/com/slowscape/   # 应用源码（SlowScapeApplication 入口）
│   ├── src/main/resources/            # application.properties
│   └── pom.xml
├── frontend/                # 前端静态资源（直接由后端或静态服务器托管）
│   ├── index.html
│   ├── assets/
│   │   ├── css/styles.css             # 全局样式 + 各场景氛围调色板
│   │   ├── js/                        # app.js auth.js data.js pages.js starfield.js ui.js ...
│   │   └── img/{aurora,land}/         # 图像资源（aurora 用于登录页 / land 用于落地页背景；watch 页星空由 starfield.js 程序化渲染，无图片依赖）
│   └── R2V_REFERENCE_SELECTION_GUIDE.md
├── deploy/postgres/         # PostgreSQL 容器初始化脚本
├── compose.yaml             # 本地完整栈（应用 + pgvector + MinIO）
├── Dockerfile               # 后端与前端的一体化运行镜像
└── design-tokens.json       # 设计系统 Token（Design Token 单一来源）
```

## 本地运行

### Docker Compose（推荐）

```bash
cp .env.example .env         # Windows PowerShell 可用：Copy-Item .env.example .env
docker compose up --build
```

应用默认访问 `http://localhost:3000`，数据库默认监听 `localhost:5433`，本地对象存储监听
`localhost:9000`。首次启动会创建
pgvector 扩展并由 Flyway 初始化表结构；应用健康状态可从 `http://localhost:3000/actuator/health` 查看。
停止服务使用 `docker compose down`；数据保存在命名卷中，只有显式执行
`docker compose down -v` 才会同时移除本地数据库与生成视频数据。
不在本机安装 Maven 时，可用 `docker build --target test .` 运行后端测试。

### 后端

```bash
cd backend
mvn spring-boot:run          # 默认端口见 application.properties
```

数据库结构由 Flyway 管理，启动时会先执行 `backend/src/main/resources/db/migration/` 下尚未应用的迁移，
随后 Hibernate 仅做结构校验。已有的 Hibernate 开发库会从基线版本 `0` 安全接管。

### 前端

前端为静态资源，由后端托管（或任意静态服务器）。开发期可直接用 `mvn spring-boot:run` 一并 serve，
默认访问 `http://localhost:3000`（或 `PORT` 指定的后端端口）。

### 环境变量（密钥一律通过环境变量注入，不要提交到仓库）

| 变量 | 说明 | 默认 |
|------|------|------|
| `DB_URL` / `DB_USER` / `DB_PASSWORD` | PostgreSQL 连接 | `jdbc:postgresql://localhost:5433/slowscape` / `postgres` / `postgres123` |
| `JWT_TOKEN_SECRET` | JWT 签名密钥（≥32 字节）；未设置时使用仅本次进程有效的随机密钥，重启会使旧登录失效 | 空 |
| `SLOWSCAPE_PRODUCTION` | 正式环境设为 `true`，启动时强制要求稳定的 JWT 密钥 | `false` |
| `ADMIN_USERNAME` / `ADMIN_PASSWORD` / `ADMIN_EMAIL` | 种子管理员；仅在设置 `ADMIN_PASSWORD` 时创建 | `admin` / 空 / `admin@mansu.app` |
| `HAPPYHORSE_API_KEY` | 万相/HappyHorse 文生视频 Key | 空（任务会明确失败） |
| `WAN_API_KEY` | DashScope 通用 Key（Embedding 复用） | 空 |
| `HAILUO_API_KEY` / `KLING_API_KEY` | 海螺 / 可灵（占位适配器） | 空 |
| `SLOWSCAPE_MOCK_ENABLED` | 显式启用后端演示生成；生产环境保持关闭 | `false` |
| `CORS_ALLOWED_ORIGINS` | 跨域来源，逗号分隔；同源托管留空 | 空 |
| `APP_PORT` / `POSTGRES_PORT` | Docker Compose 暴露到宿主机的端口 | `3000` / `5433` |
| `MINIO_PORT` / `MINIO_ROOT_USER` / `MINIO_ROOT_PASSWORD` | 本地 MinIO 端口和开发凭据；正式环境不要复用 | `9000` / `slowscape_dev` / 本地默认值 |
| `SLOWSCAPE_MEDIA_ENABLED` | 非 Compose 运行时是否启用 S3 兼容归档；未配置时生成视频不能保存为成功资产 | `false` |
| `SLOWSCAPE_MEDIA_S3_ENDPOINT` / `SLOWSCAPE_MEDIA_S3_PUBLIC_ENDPOINT` | 内部上传端点 / 浏览器可访问的签名播放端点 | 空 |
| `SLOWSCAPE_MEDIA_S3_REGION` / `SLOWSCAPE_MEDIA_S3_BUCKET` | S3 区域 / 私有桶名 | `us-east-1` / `slowscape-generated` |
| `SLOWSCAPE_MEDIA_S3_ACCESS_KEY` / `SLOWSCAPE_MEDIA_S3_SECRET_KEY` | S3 访问凭据 | 空 |
| `SLOWSCAPE_MEDIA_ALLOWED_HOSTS` | 允许下载的供应商视频域名后缀，逗号分隔；需与实际供应商 URL 匹配 | 空（Compose 默认 `aliyuncs.com`） |

> 参考 `.env.example`（已加入 `.gitignore`，不提交真实密钥）。

前端演示数据同样默认关闭。如需纯静态演示，可在加载 `api.js` 前显式设置
`window.SLOWSCAPE_DEMO_MODE = true`；正常开发和生产环境不应开启。
收藏由服务端按用户同步，浏览器保留按用户 ID 隔离的缓存；生成记录可跨页面、刷新后重新查询。观看次数和关注状态仍仅保存在当前浏览器。旧版未标记所属用户的
`slowscape.favorites`、`slowscape.feed` 等键会保留在本机，但不会自动归入任何账号；
首次同步会迁移当前账号名下、仍可访问的本地收藏；未标记所属账号的旧版收藏不会自动上传。迁移请求失败会保留本地数据并提示重试。

生成接口 `POST /api/v1/videos/generate` 支持可选的 `Idempotency-Key` 请求头（1～128 字符）。
同一用户使用相同键和相同参数重试，会返回原任务（HTTP 200）；首次创建返回 HTTP 202；
同一键用于不同参数会返回 HTTP 409。前端提交时自动附带新键，网络错误重试沿用原键，
避免请求已到达服务端但响应丢失时重复生成。每个用户最多同时有 3 个排队或处理中的任务。
生成页会先请求 `GET /api/v1/videos/generation-capability`，按默认 `standard` 档确认服务是否可用；
不可用或状态查询失败时会暂停提交并提供重新检查入口。提交时服务端仍会再次校验，防止状态变化。
服务端会对提示词做 NFKC、大小写和分隔符归一化后再执行硬拦截，额外词可通过
`SLOWSCAPE_BLOCKED_TERMS`（逗号分隔）配置。该机制只是最低防线，公网部署仍应接入专业内容安全服务。

仓库内置 GitHub Actions，提交到 `main` 或创建 PR 时会同时运行前端 Node 测试和后端 Maven 测试。

供应商生成完成后，服务端仅从白名单 HTTPS 地址下载 MP4（最多 512 MiB），写入私有 S3 兼容桶后
才标记任务成功；数据库保存对象标识，视频查询返回 30 分钟有效的签名播放地址。归档失败会明确将任务
标记为失败，不会保存可能过期的供应商地址。Compose 使用本地 MinIO 命名卷；正式环境应配置受管
S3 兼容存储及浏览器可访问的 HTTPS 签名端点，并设置强凭据和实际供应商媒体域名。
前端在签名链接临近到期或播放出错时按视频 ID 刷新地址；下载前也会重新获取地址。
归档使用独立线程池（最多 2 个并行、8 个排队），不会占用供应商提交与轮询线程；超过容量的任务
会以 `MEDIA_ARCHIVE_BUSY` 明确失败，避免无上限堆积视频临时文件。
删除生成视频时，数据库会在同一事务中写入对象存储清理记录；若删除对象失败，后台按退避间隔重试，
避免丢失引用后形成无法追踪的孤儿文件。

进程内生成任务使用实例租约：运行中的实例每 30 秒续租，租约过期后其他实例才会将遗留任务
标记为失败；正常关闭只清理本实例的任务。V3 迁移会给旧版本进行中的任务留出 15 分钟宽限期。
此机制避免滚动部署时误伤其他实例，但不会跨进程恢复供应商轮询；任务中断后仍需重新生成。

## 核心亮点

- **沉浸式 watch 页**：视频与内容居中左右分栏，两侧留白透出程序化渲染的星空背景。
- **零图片星空背景**（`assets/js/starfield.js`）：canvas 实时绘制 fbm 星云气体云 + 斜向银河带 + 多色温星点 +
  亮星衍射十字 + 镜头暗角 + 大气辉光，全程序化、无外部图片依赖、无模糊/撞色问题。
- **场景氛围系统**：6 套调色板（`dusk_coast` / `misty_wheat` / `rainy_forest` / `snowy_pine` / `free` / `gradient`），
  颜色全部由 CSS 变量承载，切换时平滑过渡。可通过 `pages.js` 的 `WATCH_MOOD_OVERRIDE` 统一锁定某个氛围。
- **设计系统 Token**：`design-tokens.json` 为单一来源，前端样式全程引用。

## 说明

- 本地 H2 数据库文件（`*.mv.db` / `*.trace.db` / `*.lock.db`）不纳入版本控制。
- 构建产物（`backend/target/`、`backend/BOOT-INF/`）不纳入版本控制。

## 本轮完善后的使用与验证

- 游客根路径直接进入精选风景；精选单片使用公开的 `GET /api/v1/videos/library/{id}`，用户生成资产仍要求所有权。
- “风景册”包括生成记录、排队／处理中任务取消、失败原因、作品重命名和两次点击确认删除。取消不保证供应商停止，已经提交的任务可能继续消耗供应商额度。
- 真实任务追踪独立于页面：有进行中任务时每 5 秒同步，否则每 30 秒同步；标签页隐藏时暂停定时查询，返回时重新同步。服务端进程重启仍按租约将中断任务标为失败，不恢复供应商任务。
- 收藏使用幂等 PUT／DELETE，按认证用户隔离。作品删除同时清理评论、任务资产引用、收藏和媒体清理记录。
- 完整历史与收藏按服务端分页加载；分页失败时不会把部分列表当作完整列表清空缓存。当前实现会加载全部个人历史，超大历史规模宜进一步采用按需分页。
- 生成可用性包含供应商配置、归档配置与短时缓存的桶访问检查；该检查不保证供应商额度充足或每次上传必然成功。
- 上传前预留对象清理记录，成功后解除；保存失败、取消或进程异常留下的对象可重试清理。后台清理会保护仍被数据库资产引用的对象。预留记录有 1 小时宽限期，避免删除正在上传的对象。
- 真实生成作品不借用参考图或随机精选图当成片封面，卡片按需加载真实视频的暂停帧；暂不提供独立服务端缩略图文件。素材源暂时不可达时仍可能无法显示封面。
- 精选素材显示来源 Mixkit，源信息不等同于本次已核验每条素材授权。存储文案不再承诺永久保留；备份、保留策略与恢复演练仍需运营方安排。

### 可配置的生成限额

| 环境变量 | 默认 | 含义 |
|---|---:|---|
| `SLOWSCAPE_USER_MINUTE_LIMIT` | 3 | 每用户滚动 60 秒内接受的提交数 |
| `SLOWSCAPE_USER_DAILY_SECONDS` | 300 | 每用户每 UTC 日预留的生成秒数 |
| `SLOWSCAPE_GLOBAL_DAILY_SECONDS` | 3000 | 全站每 UTC 日预留的生成秒数 |
| `SLOWSCAPE_GLOBAL_ACTIVE_LIMIT` | 20 | 全站排队／处理中的任务上限 |

这些是保守的应用容量默认值，**不是金额预算或供应商定价承诺**。需要运营者按实际额度调整。
幂等重放不再次占用预算；接受后取消、失败、Mock 生成均不退回预留预算，防止通过取消绕过限制。
V6／V7 迁移由 Flyway 自动执行；旧历史的预算时间置为历史基线，不会在升级当天集中扣减预算。
限额在数据库全局锁下检查，可覆盖多实例；现有单元／集成验证使用 H2，实际 PostgreSQL 并发行为仍需验证。

### 测试

`node --test frontend/tests/*.test.js` 和 `mvn -B -f backend/pom.xml test` 分别运行前端与后端回归。
可选浏览器验收：先运行后端测试，确保 `backend/target/surefire-reports` 包含完整测试 classpath；
提供已安装的 Playwright 模块（`PLAYWRIGHT_MODULE`）及 JDK 17 Java 路径（`SLOWSCAPE_TEST_JAVA`），
运行 `node frontend/tests/browser-smoke.cjs`。可选 `SLOWSCAPE_TEST_FFMPEG` 使用已有编码器制作本地视频夹具。
此脚本仅启用临时 H2 和 Mock 生成，强制供应商 Key 为空，阻断浏览器外部请求；不连接真实业务数据库。
截图与服务日志写入被 Git 忽略的 `backend/target/browser-smoke/`。

舒缓成片验收及未覆盖的生产事项见 [质量验收清单](QUALITY_CHECKLIST.md)。
