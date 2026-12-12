# 基于华为云的轻量化 IaaS 资源管控平台

> 云计算轻量化 IaaS 资源管控平台开源项目  
> 前后端分离 B/S 架构：Spring Boot 3.3.5 + MyBatis-Plus + MySQL 8.0 + Redis 7 + Vue 3 + TypeScript + Element Plus + ECharts + Huawei Cloud Java SDK (`core` / `ecs` / `ims` / `bss` / `evs` / `vpc` / `eip` / `ces` / `esdk-obs-java`)

## 1. 目录结构与核心能力

- `backend/` — Spring Boot 3.3.5 (Java 17) 后端工程（含 Maven Wrapper 与 182 个单元测试/WebMvcTest 切片用例：Phase 1–13 基线 157 个 + P0/P1 安全与并发回归 25 个）
- `frontend/` — Vue 3 + Vite + TypeScript + Element Plus + ECharts 前端控制台工程（`pnpm`）
- **五大核心管控模块**：账号与配额防超支管控、ECS 弹性云主机生命周期（含 SSH 密钥对与初始化引导）、EVS/OBS 云存储管理、VPC/子网/安全组/EIP 云网络管控、CES 监控告警与操作审计日志。
- **核心工程亮点（Phase 6–13）**：
  1. **自定义规格与租期防超支（Phase 6A/6C & 8A/8D）**：支持 `1–8` 核 vCPU / `1–16` GB 内存 / `40–200` GB 系统盘自由选配、华为云官方规格自动向上兼容匹配、实时费用预估，以及保留**永久（不限租期）**与**定时租期 / 快捷续期**（严禁 `0` 小时）的双轨 `STOP`/`DELETE` 资源租期调度。
  2. **拟真 CES 监控与压测演练（Phase 6A/6C & 13A）**：按实例 `createdAt` 截断创建时间前空档历史点（ECharts `connectNulls: false`），并在 `mock` 模式下支持显式切换 `NORMAL` / `CPU_SPIKE` / `DISK_IO_SPIKE` / `NET_SPIKE` 四档演练负载，支持告警确认与闭环处理。
  3. **成本估算与防超支省钱看板（Phase 6B/6D & 12A）**：在 `DashboardView` 实时计算小时/日/月开销、定时关机累计节省闲置小时与省钱金额，并展示高开销云主机 Top 5 及 FinOps 闲置浪费治理。
  4. **IaaS 资源关联拓扑与配额扩容审批闭环（Phase 6B/6D）**：提供基于 ECharts Graph 的 `VPC → 子网 → ECS ↔ EVS / EIP` 交互拓扑图（红色高亮未读告警节点），以及用户提交扩容申请、管理员一键通过生效的在线审批工作流。
  5. **ECS 交付安全链路与全生命周期运维（Phase 7A/7C & 11A）**：支持平台内建 RSA SSH 密钥对托管与私钥一次性下载、ECS 创建一键装配 VPC/子网/安全组/自动 EIP、Cloud-Init 初始化模板、`SSH 连接向导与逐项预检`、ECS 删除保护、在线变配/重启/重装及切换 OS、`DangerConfirmDialog` 二次确认门禁。
  6. **存储快照、私有镜像与云边协同探测（Phase 7B/7D & 11B/11C & 13A）**：提供安全组入向 `0.0.0.0/0` 敏感端口高危评级与快速模板、ECS 键值标签筛选与批量编排、云端状态漂移同步、OBS 对象限时预签名分享链接，以及 EVS 快照、自动快照策略与 IMS 私有镜像制作/克隆。
  7. **华为云实盘增强与 OpenAPI 可观测性（Phase 8A–8D & 10A–10B）**：接入 `huaweicloud-sdk-ims` 动态目录与统一中文异常翻译器、基于 `ShowServerRemoteConsole` 的 **Web VNC 远程控制台**、管理员 **6 服务分类诊断自检**、`cloud_api_log` 调用可观测与 **8 类存量云资源分页幂等纳管**（`/api/v1/system/cloud-sync`），并采用 KubeSphere/KubeDesign 风格重塑控制台 UI。
  8. **华为云 BSS 实时按需询价与安全合规治理（Phase 9A–9B & 12A）**：接入 `huaweicloud-sdk-bss` (`BssRegion.CN_NORTH_1`) 调用 `ListOnDemandResourceRatings` 查询实时按需单价（Redis 缓存 1800s）；权限缺失或非标规格时优雅降级至本地参考价，并提供 SecOps 合规体检与企业级 CSV 导出。
- [sql/schema.sql](sql/schema.sql) — MySQL 8.0 全量建表 DDL 与初始化种子数据
- [docker/docker-compose.yml](docker/docker-compose.yml) — 本地 MySQL 8.0 与 Redis 7 容器编排
- [tests/postman/](tests/postman/huawei-iaas-platform.postman_collection.json) — Postman 全链路功能与异常防护测试集合及本地环境配置
- [tests/jmeter/](tests/jmeter/iaas-local-benchmark.jmx) — JMeter 本地核心接口并发基准压测脚本（登录认证 / Redis 缓存查询 / 本地审计写入）
- **设计、运维与答辩文档**：
  - [docs/01-architecture.md](docs/01-architecture.md) — 系统总体架构、五大功能模块与时序图
  - [docs/02-database-er.md](docs/02-database-er.md) — 数据库 E-R 图与 24 张表结构字典
  - [docs/03-api-contract.md](docs/03-api-contract.md) — 前后端 RESTful API 契约与错误码规范
  - [docs/04-deployment-ops.md](docs/04-deployment-ops.md) — 环境部署、Nginx 反代、Redis Keyspace 与故障排查手册
  - [docs/05-huaweicloud-integration-guide.md](docs/05-huaweicloud-integration-guide.md) — 华为云 IAM 最小权限配置与低成本真机冒烟联调指南
  - [docs/06-test-and-benchmark-guide.md](docs/06-test-and-benchmark-guide.md) — Postman 用例矩阵、JMeter 压测填报模板与 4 分钟答辩演示脚本

## 2. 快速启动（Windows PowerShell）

### 2.1 初始化配置与基础中间件

```powershell
Copy-Item .env.example .env
docker compose --env-file .env -f docker/docker-compose.yml up -d
```

> 说明：项目根目录 `.env` 为唯一配置源，后端 `application.yml`（通过 `spring.config.import`）与上述 Docker Compose 命令均读取同一份根目录 `.env`。修改 `MYSQL_PASSWORD` 等变量后两端同时生效（若 MySQL 持久化卷已初始化过，更改密码需重建卷或同步更新库内用户密码）。

### 2.2 启动后端服务（默认 `http://localhost:8080`）

```powershell
if (-not $env:JAVA_HOME) {
  $env:JAVA_HOME = Split-Path (Split-Path (Get-Command java).Source -Parent) -Parent
}
cd backend
.\mvnw.cmd spring-boot:run
```

默认以 `CLOUD_MODE=mock` 运行，内置拟真状态机、确定性 CES 指标曲线及 `fail-cloud` / `high-load` 联调钩子，无需真实华为云 AK/SK 即可完成全功能演示。如需接入真实华为云环境，请按 [docs/05-huaweicloud-integration-guide.md](docs/05-huaweicloud-integration-guide.md) 配置 IAM 子账号凭证并设置 `CLOUD_MODE=huaweicloud`（同时必须将 `OBS_PRESIGN_SECRET`、`JWT_SECRET`、`MYSQL_PASSWORD` 替换为独立强凭据，否则后端启动校验会拒绝启动）。

> **Swagger / OpenAPI 文档开关**：接口文档默认关闭（访问 `/swagger-ui.html` 与 `/v3/api-docs` 返回 404）。仅当在 `.env` 中同时满足 `CLOUD_MODE=mock` 且设置 `SWAGGER_ENABLED=true` 时才开放。

### 2.3 启动前端服务（默认 `http://localhost:5173`）

```powershell
cd frontend
pnpm install
pnpm run dev
```

## 3. 回归验证与基准压测命令

```powershell
# 1. 后端单元测试与 MockMvc 切片测试（无需外部 MySQL/Redis/公有云）
cd backend
.\mvnw.cmd test

# 2. 前端类型检查与生产构建
cd ..\frontend
pnpm run build

# 3. JMeter 本地核心接口并发压测（需先启动本地 MySQL + Redis + 后端服务）
jmeter -n -t tests/jmeter/iaas-local-benchmark.jmx -l tests/jmeter/out/results.jtl -e -o tests/jmeter/out/html-report
```

## 4. 默认初始化账号（Seed Data）

- 管理员账号：`admin` / 密码：`Admin@123456`（角色 `ADMIN`，默认配额：20 ECS / 64 vCPU / 128 GB / 2000 GB EVS / 10 EIP）
- 实训用户账号：`student01` / 密码：`Student@123456`（角色 `USER`，默认配额：3 ECS / 8 vCPU / 16 GB / 200 GB EVS / 2 EIP）
- 上述密码在 [sql/schema.sql](sql/schema.sql) 中均以标准 BCrypt 哈希存储，仅用于本地开发与答辩演示环境，部署上线前请及时修改。
