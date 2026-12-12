# 系统测试与性能基准验证指南

本文档汇总本平台的自动化单元测试基线、Postman 全链路功能与异常防护测试用例矩阵、JMeter 本地核心接口并发压测方案，以及毕业答辩演示脚本，可直接作为毕业论文第五章（系统测试与结果分析）素材使用。

---

## 1. 自动化单元与切片测试基线

在代码仓库本地无需启动 MySQL、Redis 或华为云网络即可执行：

```powershell
# 后端全量测试（182 个用例：Phase 1–13 基线 157 个 + P0/P1 安全与并发回归 25 个，覆盖 JWT/RBAC、会话失效与登录限流、OBS 预签名隔离、配额并发锁与补偿、审计脱敏、自定义规格/动态 AZ 与 IMS 镜像目录、永久与快捷续期租约、密钥对/网络装配/SSH与Web VNC控制台/防误删/Cloud-Init、安全组风险与模板/标签与批量编排/全景概览/状态漂移同步/6服务连通性诊断/存量资源一键纳管、EVS/OBS/快照/私有镜像、CIDR/EIP、CES/模拟压测/告警闭环、BSS按需实时询价/FinOps与SecOps治理）
if (-not $env:JAVA_HOME) {
  $env:JAVA_HOME = Split-Path (Split-Path (Get-Command java).Source -Parent) -Parent
}
cd backend
.\mvnw.cmd test

# 前端 TypeScript 类型校验与生产构建
cd ..\frontend
pnpm run build
```

---

## 2. Postman 全链路功能与异常测试用例矩阵

已提供可直接导入 Postman / Newman 的集合与环境变量文件：
- 集合文件：[tests/postman/huawei-iaas-platform.postman_collection.json](../tests/postman/huawei-iaas-platform.postman_collection.json)
- 环境变量：[tests/postman/local.postman_environment.json](../tests/postman/local.postman_environment.json)

### 2.1 用例矩阵（6 大分组，覆盖正向流程与全部安全防护边界）

| 分组 | 用例编号 | 接口路径 | 测试目标与预期结果 |
| --- | --- | --- | --- |
| **01-Health & Auth** | P-01 | `GET /api/v1/health` | 返回 `200 UP` 与 `cloudMode` |
| | P-02 | `POST /api/v1/auth/login` | `admin` / `student01` 登录成功，签发 JWT 并自动写入环境变量 |
| | P-03 | `GET /api/v1/auth/me` | 返回个人信息与角色权限，响应不含 `passwordHash` 及 AK/SK |
| **02-Exception & Security Guardrails** | E-01 | `GET /api/v1/auth/me`（无 Token） | 未携带凭证拦截返回 HTTP `401` |
| | E-02 | `POST /api/v1/auth/login`（空参数）/ `POST /api/v1/network/vpcs`（`8.8.8.0/24`） | 参数校验与非 RFC 1918 公网 CIDR 拦截返回 HTTP `400` |
| | E-03 | `GET /api/v1/users`、`PUT /api/v1/quotas/2`（`student01`） | 普通用户越权访问管理员接口返回 HTTP `403` |
| | E-04 | `DELETE /api/v1/network/vpcs/{adminVpcId}`（`student01`） | 跨用户资源越权操作返回 HTTP `403` |
| | E-05 | `POST /api/v1/evs`（`sizeGb: 500` 超出 200GB 配额） | 配额硬上限阻断返回 HTTP `409`（且不触发云接口调用） |
| | E-06 | `POST /api/v1/evs`（`name: "fail-cloud-evs"`） | 模拟云厂商 API 故障，返回 HTTP `502` 与友好错误信息 |
| **03-ECS Lifecycle** | C-01 ~ C-06 | `/api/v1/ecs/**` & `/api/v1/tasks/{taskId}` | 规格查询、异步创建与任务轮询、Redis 缓存读取与 `forceRefresh`、自动关机设置、改密、启停重启 |
| **04-Storage** | S-01 ~ S-04 | `/api/v1/evs/**` & `/api/v1/obs/**` | EVS 创建/挂载/卸载/删除；OBS 建桶/列举对象/删空桶（另附 Postman `form-data` 文件上传说明） |
| **05-Network** | N-01 ~ N-06 | `/api/v1/network/**` | VPC/子网创建、子网 CIDR 重叠拦截 (`409`)、安全组与规则增删、EIP 申请/绑定/解绑/释放 |
| **06-Monitor & Audit** | M-01 ~ M-05 | `/api/v1/monitor/**` & `/api/v1/audit-logs` | 5 项 CES 指标查询、非法时间范围 (`400`)、告警规则触发评估、未读数与全部已读、审计日志明文密码零泄露校验 |

> **Runner 运行提示**：因 `CLOUD_MOCK_ASYNC_DELAY_MS` 默认为 `1500` ms，使用 Postman Collection Runner 全自动顺序执行时，建议将请求间隔 **Delay** 设为 `1800` ms，以确保异步创建完成且状态转为 `RUNNING` 后再执行挂载、绑定与关机操作。

---

## 3. JMeter 本地核心接口并发基准压测方案

已提供可复用的测试计划文件：[tests/jmeter/iaas-local-benchmark.jmx](../tests/jmeter/iaas-local-benchmark.jmx)。

### 3.1 压测范围边界设计说明
为避免公有云厂商 OpenAPI QPS 限流与按量计费风险，JMeter 仅针对**平台本地核心高频链路**开展并发压测：
1. **Setup Thread Group**：使用 `student01` 与 `admin` 各登录 1 次，提取 Token 存入 JMeter 全局属性 `authToken` / `adminToken`。
2. **TG1 — 认证登录并发（`POST /api/v1/auth/login`）**：验证 BCrypt + JWT 签发 + Redis Token 写入与 MySQL 审计记录在高并发下的吞吐能力（默认 20 线程 × 10 循环 = 200 样本）。
3. **TG2 — Redis 缓存读加速（`GET /api/v1/ecs?page=1&size=10&forceRefresh=false`）**：验证引入 Redis 列表缓存后核心控制台高并发读场景的响应时延与 TPS（默认 50 线程 × 20 循环 = 1000 样本）。
4. **TG3 — 本地审计写与查询混合（`PUT /api/v1/quotas/2` + `GET /api/v1/audit-logs?module=QUOTA`）**：采用幂等本地配额参数更新验证 `@AuditLog` AOP 切面写入与审计日志检索并发稳定性，全程不触发外部云 API（默认 20 线程 × 10 循环 = 400 样本）。

### 3.2 CLI 非图形模式执行与报告生成

请先启动本地 MySQL、Redis 与 `CLOUD_MODE=mock` 后端服务，然后执行：

```powershell
# 创建输出目录后运行压测并生成 HTML 报告
New-Item -ItemType Directory -Force -Path tests/jmeter/out | Out-Null
jmeter -n -t tests/jmeter/iaas-local-benchmark.jmx `
  -Jhost=localhost -Jport=8080 `
  -JloginThreads=20 -JloginLoops=10 `
  -JcacheThreads=50 -JcacheLoops=20 `
  -JauditThreads=20 -JauditLoops=10 `
  -l tests/jmeter/out/results.jtl `
  -e -o tests/jmeter/out/html-report
```

### 3.3 本地基准压测结果记录表（论文填报模板）

| 压测场景 | 并发线程数 | 总样本数 (Samples) | 平均响应时间 (Avg, ms) | P95 响应时间 (ms) | P99 响应时间 (ms) | 吞吐量 (TPS) | 错误率 (Error %) |
| --- | --- | --- | --- | --- | --- | --- | --- |
| TG1: 登录认证 (`POST /auth/login`) | 20 | 200 | _待实测填写_ | _待实测填写_ | _待实测填写_ | _待实测填写_ | 0.00% |
| TG2: ECS Redis 缓存查询 (`forceRefresh=false`) | 50 | 1000 | _待实测填写_ | _待实测填写_ | _待实测填写_ | _待实测填写_ | 0.00% |
| TG3: `@AuditLog` 写入 (`PUT /quotas/2`) | 20 | 200 | _待实测填写_ | _待实测填写_ | _待实测填写_ | _待实测填写_ | 0.00% |
| TG3: 审计日志检索 (`GET /audit-logs`) | 20 | 200 | _待实测填写_ | _待实测填写_ | _待实测填写_ | _待实测填写_ | 0.00% |

### 3.4 性能瓶颈与优化分析要点（论文撰写参考）
- **缓存读写比优化**：`GET /api/v1/ecs` 命中 Redis (`iaas:ecs:list:*`) 时直接反序列化返回，免去 MySQL 分页排序与多表关联开销；在实例增删改及 EIP 绑定解绑时主动驱逐缓存，兼顾高并发性能与数据一致性。
- **BCrypt 计算 CPU 占用**：`TG1` 登录接口瓶颈通常位于 `BCryptPasswordEncoder`（cost=10）故意设计的慢哈希计算开销，建议结合后续扩展的网关限流与已签发 JWT + Redis Token 快速鉴权降低登录接口压力。
- **异步任务解耦**：云主机创建/销毁耗时由独立线程池 `@Async("iaasAsyncExecutor")` 异步承担，前端通过 `/api/v1/tasks/{taskId}` + Redis 缓存短轮询追踪状态，避免 Tomcat 工作线程阻塞。

---

## 4. 毕业答辩 4 分钟系统演示脚本

1. **开场、KubeDesign 控制台与 BSS 计价展示（0:00 – 0:45）**：以 KubeDesign 分屏登录进入平台，展示 2:1 布局 `DashboardView` 实时配额条与**费用估算与防超支省钱看板**（当前小时/日/月开销、定时关机累计节省闲置小时与省钱金额、高开销 Top 5 实例，以及华为云 BSS 实时询价 / 本地参考价透明来源徽标与降级提示），说明顶部实时运行状态胶囊与 `Cloud*Client` 策略接口解耦 `mock` / `huaweicloud` 双模式。
2. **RBAC 与配额扩容审批闭环（0:45 – 1:30）**：以 `student01` 登录演示无管理员菜单、超配额创建被精准拦截后点击“申请配额扩容”提交工单；切换 `admin` 在左侧带红点徽标的“配额审批”中心一键“通过”，验证成员配额即时生效。
3. **ECS 动态目录、自定义规格与无 0 小时租期续期（1:30 – 2:20）**：打开 ECS 创建向导展示动态可用区（AZ）与 `IMS 公共镜像 / Mock 镜像` 来源及最小系统盘约束，切换“自定义配置”选配 vCPU/内存/系统盘大小，展示**BSS 实时费用估算与来源标签、华为云官方规格向上兼容提示**及**永久 / 定时租期**设置；创建后在控制台演示“租期续期与管理”弹窗（`+2h/+24h/+72h` 快捷续期与设为永久）以及 **Web VNC 控制台** / SSH 远程连接向导。
4. **存储、网络与 ECharts 资源拓扑闭环（2:20 – 3:10）**：在 `StorageConsoleView` 创建挂载 EVS、上传下载 OBS；在 `NetworkConsoleView` 演示 VPC/子网 CIDR 校验、安全组规则（含 `huaweicloud` 模式仅允许 `allow` 约束）与 EIP 绑定；切入**资源拓扑 (`/topology`)**，演示 `VPC → 子网 → ECS ↔ EVS / EIP` 力导向/环形关系图与点击节点抽屉跳转。
5. **安全治理、6 服务连通性诊断与存量资源纳管收尾（3:10 – 4:00）**：在 `KeyPairConsoleView` 生成 RSA 密钥并用于 ECS 装配（支持自动分配 EIP、Cloud-Init 模板与删除保护开关），点击实例名称打开 **ECS 全景视图抽屉** 并演示状态同步、标签筛选与批量关机；在 `NetworkConsoleView` 演示安全组快速模板与高危 `0.0.0.0/0` 警告、在 `StorageConsoleView` 生成 OBS 对象临时预签名分享链接；在 `MonitorConsoleView` 触发 `CPU_SPIKE` 模拟压测告警（仅 `mock` 模式可见），最后在 `DashboardView` 管理员面板演示“华为云 6 服务连通自检”与“同步云端存量资源”一键纳管及审计日志核验。
