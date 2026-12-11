# 华为云真机联调与最小权限 IAM 接入指南

本平台默认在 `CLOUD_MODE=mock` 下运行（所有业务流程、异步任务、配额管控、监控与告警均可零成本本地验证）。当需要进行华为云真实公有云联调时，请严格遵循下述**最小权限原则（Principle of Least Privilege）**与**防超支低成本核验流程**。

---

## 1. IAM 子账号创建与最小权限策略

**严禁直接使用华为云主账号 AK/SK 或授予 `AdministratorAccess` / `Tenant Administrator` 全局权限！**

### 1.1 创建专用子账号
1. 使用主账号登录华为云 **统一身份认证服务（IAM）** 控制台。
2. 新建用户组，例如 `iaas-platform-lab-group`。
3. 新建 IAM 用户，例如 `iaas-platform-sdk-bot`，访问方式仅勾选 **编程访问（Access Key）**，并加入上述用户组。
4. 下载生成的 `credentials.csv`，妥善保存 `Access Key Id (AK)` 与 `Secret Access Key (SK)`，切勿提交到 Git 仓库。

### 1.2 推荐授予的最小系统策略（作用域：目标 Region 项目，如 `cn-north-4`）

| 平台模块 | 对应华为云服务 | 建议授予策略（按需选择） | 安全边界说明 |
| --- | --- | --- | --- |
| 云主机管理 | 弹性云服务器 ECS | `ECS FullAccess`（或自定义仅含 Server 查询/创建/启停/重启/改密/删机/Job 查询/VNC） | 仅授权目标测试 Region 项目 |
| 镜像服务 | 镜像服务 IMS | `IMS ReadOnlyAccess` | 用于动态拉取公共镜像列表与最小系统盘约束 |
| 云硬盘管理 | 云硬盘 EVS | `EVS FullAccess`（或自定义卷查询/创建/删除及挂载关联） | 禁止跨项目操作 |
| 对象存储 | 对象存储服务 OBS | `OBS OperateAccess`（仅桶与对象读写删，不含账户级策略修改） | 建议配合专用测试桶前缀 |
| 云网络 | 虚拟私有云 VPC / EIP | `VPC FullAccess`（含 VPC、子网、安全组、安全组规则、EIP 绑定与释放） | 不授予专线/VPN/NAT 高危网关权限（注：VPC v2 安全组规则仅支持 `allow`） |
| 云监控 | 云监控服务 CES | `CES ReadOnlyAccess` | 平台仅调用 `ShowMetricData` 查询指标，告警判断由平台本地调度器完成 |
| 费用询价（可选） | 费用中心 BSS | `BSS ReadOnlyAccess`（仅需只读按需价格查询，不含订单/支付权限） | 可选授予；若缺失权限或接口暂不可用，平台将自动降级为本地公开参考价并透出降级说明 |

> **明确排除的高危权限**：**禁止**授予 `IAM FullAccess`（账号与权限篡改）、`BSS FullAccess` / **费用中心写权限**（订单支付、包周期续费、代金券核销）、`EPS`（企业项目）等写权限。

---

## 2. 环境变量配置（切换至 `huaweicloud` 模式）

1. 在华为云控制台右上角用户名 → **我的凭证 → API 凭证** 中查看目标区域（如 `cn-north-4` 华北-北京四）对应的 **项目 ID（Project ID）**。
2. 在项目根目录 `.env` 中配置以下环境变量（Spring Boot 启动前注入会话或配置）：

```dotenv
CLOUD_MODE=huaweicloud
HUAWEICLOUD_AK=<your-iam-subaccount-ak>
HUAWEICLOUD_SK=<your-iam-subaccount-sk>
HUAWEICLOUD_PROJECT_ID=<your-region-project-id>
HUAWEICLOUD_REGION=cn-north-4
HUAWEICLOUD_OBS_ENDPOINT=https://obs.cn-north-4.myhuaweicloud.com
```

3. 启动后端并确认 `/api/v1/health` 返回：
   ```json
   {
     "code": 200,
     "data": {
       "status": "UP",
       "cloudMode": "huaweicloud"
     }
   }
   ```
   > 若未填写 AK/SK 时误设为 `huaweicloud`，各 Adapter（`HuaweiCloudEcsClient` / `Evs` / `Obs` / `Network` / `Ces`）均采用**懒加载机制**：Spring Boot 仍能正常启动，仅在实际触发云操作时抛出 `502 CLOUD_API_ERROR` 中文提示。

---

## 3. 低成本真机冒烟测试清单（Pay-Per-Use）

为避免毕业设计联调期间产生不必要费用，建议严格按以下顺序完成单次 5 分钟级低成本验证：

| 步骤 | 操作内容 | 推荐参数 / 选型 | 验证要点 |
| --- | --- | --- | --- |
| 1 | 准备网络基础资源 | VPC `192.168.0.0/16` + 子网 `192.168.1.0/24` + 安全组 | 在华为云 VPC 控制台确认资源出现且名称一致 |
| 2 | 创建最小按需 ECS | 规格 `s6.small.1`（1C1G）+ 镜像 `ubuntu-22.04-server-amd64` + 按小时计费 | 平台轮询 `/api/v1/tasks/{taskId}` 由 `CREATING` 自动转为 `RUNNING` 并回填 `privateIp` |
| 3 | 验证监控曲线 | 等待 2–3 分钟后在监控页查询 `15m` 指标 | `HuaweiCloudCesClient` 返回真实 `SYS.ECS` 数据点数并自动完成 Byte/s → KB/s 换算 |
| 4 | 验证 EVS / EIP / OBS | 申请 10GB 按需盘挂载卸载；申请 1Mbps 按流量 EIP 绑定解绑；建桶上传 1 个 txt 测试文件下载 | 操作完成后立即卸载与解绑 |
| 5 | **清理防超支（关键）** | 按顺序删除：**卸载并删 EVS → 解绑并释放 EIP → 清空并删 OBS 桶 → 删 ECS → 删安全组/子网/VPC** | 登录华为云控制台确认测试资源全部清空、无残留按需计费实例 |
| 6 | 安全审计复核 | 检查 `/api/v1/auth/me`、前端 Network 面板与 `/api/v1/audit-logs` | 确认返回报文与审计记录中均无 AK/SK 与明文密码泄露 |

---

## 4. Phase 8 真机实盘增强能力说明

1. **动态可用区 / 规格 / IMS 公共镜像目录（`GET /api/v1/ecs/specs`）**：接入 `huaweicloud-sdk-ims` 实时拉取可用区（AZ）及公共镜像列表（含 `minDiskGb` 系统盘底线与 Redis 缓存），支持向导内一键 `forceRefresh=true` 刷新目录；异常场景经 `HuaweiCloudErrorTranslator` 统一翻译为中文排障提示。
2. **Web VNC 免密远程控制台（`POST /api/v1/ecs/{id}/remote-console`）**：仅限 `RUNNING` 实例；真机模式调用 `ShowServerRemoteConsole` 返回华为云 `noVNC` 交互地址，`mock` 模式展示演示会话卡片。
3. **6 服务只读连通性与分类诊断（`POST /api/v1/system/cloud-connectivity`）**：管理员一键对 `ECS` / `IMS` / `EVS` / `OBS` / `VPC_EIP` / `CES` 发起只读探针，输出 `OK` / `MISSING_CREDENTIALS` / `AUTH_FAILED` / `IAM_PERMISSION_DENIED` / `PROJECT_REGION_MISMATCH` / `RATE_LIMITED` / `API_ERROR` 分类诊断与修复建议（响应中绝不回传 AK/SK 明文）。
4. **存量云资源幂等一键纳管（`POST /api/v1/system/cloud-sync`）**：按 `KEYPAIR → VPC → SUBNET → SECURITY_GROUP → ECS → EVS → EIP → OBS` 依赖顺序拉取华为云存量资源并对齐本地库状态，支持重复幂等执行与 8 类资源逐项统计汇总。
5. **BSS 按需实时询价与透明降级（`/api/v1/analytics/cost-estimate` & `cost-overview`）**：`huaweicloud` 模式下自动通过 `huaweicloud-sdk-bss` (`BssRegion.CN_NORTH_1`) 调用 `ListOnDemandResourceRatings` 查询 ECS/EVS/EIP 实时按需单价（Redis 缓存 1800s）；若子账号未授予 `BSS ReadOnlyAccess` 权限或接口暂不可用，自动降级为 `HuaweiFlavorCatalog` 本地参考价，并在响应体返回 `pricingSource`（`HUAWEICLOUD_BSS` \| `LOCAL_REFERENCE`）与 `fallbackReason`。

---

## 5. Phase 10 生产稳健性与真机可观测能力

1. **IAM `KeystoneListProjects` 自动发现与 Project ID 解析优先级**：
   - `CloudProjectResolver` 解析顺序为：**显式 `HUAWEICLOUD_PROJECT_ID`（`CONFIGURED`） > IAM `KeystoneListProjects` 按 `region` 匹配启用项目（`IAM_AUTO_DISCOVERED`） > `MISSING`**。
   - `.env` 中可留空 `HUAWEICLOUD_PROJECT_ID`，仅配置子账号 `AK` / `SK` 与目标 `HUAWEICLOUD_REGION` 即可由平台自动发现并缓存对应区域的 Project ID（Redis 键 `iaas:cloud:iam:projects:<mode>`，默认 TTL 600s）。
   - 7 服务连通性探针（`POST /api/v1/system/cloud-connectivity`）将 `IAM` 置于首位探测，并可通过 `GET /api/v1/system/cloud-regions` 查看已发现可用地域列表。

2. **统一超时/重试基线与 `cloud_api_log` 排障闭环**：
   - `HuaweiCloudHttpConfigFactory` 统一配置 SDK v3（5s 连接 / 15s 读取，单位秒）与 OBS `ObsConfiguration`（5000ms 连接 / 15000ms 读取，单位毫秒），并通过 `HttpListener` 提取响应头 `X-Request-Id`。
   - `CloudCallExecutor` 仅对 `readOnly=true` 的只读查询在遇到 `ConnectionException` / `RequestTimeoutException` / `429` / `5xx` 时最多退避重试 2 次；所有创建/启停/挂载/删除等写操作**绝不自动重试**。
   - 每次云端调用（含请求耗时、HTTP 状态、`X-Request-Id`、重试次数、分类与脱敏错误信息）异步落库至 `cloud_api_log`（保留 14 天且上限 50,000 行，每日 03:30 自动清理），管理员可在控制台 **系统管理 → 操作审计日志 → 云端调用日志** 按服务/结果/关键词过滤并一键复制 `X-Request-Id`。

3. **4-Wave 异步存量纳管、可重入锁与 100 页分页熔断**：
   - `POST /api/v1/system/cloud-sync/async` 通过 Redis `SET NX EX`（及单机 `AtomicBoolean` 降级）互斥加锁，并发重复触发直接返回 HTTP `409 Conflict` 及运行中的 `taskId`。
   - 按 `Wave 1 (KEYPAIR/VPC/OBS) → Wave 2 (SUBNET/SECURITY_GROUP) → Wave 3 (ECS) → Wave 4 (EVS/EIP)` 分波受限并发拉取；单类别拉取失败时仅标记该类别 `FAILED`，**绝不清空或覆盖本地既有数据**；`PaginationGuard` 对所有列表分页强制执行 `maxPages=100` 与重复 `marker` 防循环熔断。

4. **BSS 账户余额三态契约与 `.linux` 规格后缀标准化**：
   - `GET /api/v1/analytics/account-balance`（仅 `ADMIN`）严守三态契约：`AVAILABLE` 返回真实换算后的 `availableAmount`（元）与 `currency` 并缓存 300s；`MOCK_MODE` / `PERMISSION_DENIED` / `UNAVAILABLE` 均严格返回 `availableAmount: null`，前端统一展示 `--` 与语义原因标签，绝不伪造 `¥0.00`。
   - `ListOnDemandResourceRatings` 自动规范化 ECS `resourceSpec` 的 `.linux` 后缀（避免重复拼接），并结合 `CloudProjectResolver` 传入真实 `projectId`。

5. **首日真机 5 步快速冒烟验收清单**：
   1. 检查顶部导航栏环境胶囊浮窗及 `GET /api/v1/system/cloud-regions`，确认 `cloudMode`、`region` 与 `projectIdSource` 符合预期。
   2. 在总览页点击 **立即检测**，确认 `IAM / ECS / IMS / EVS / OBS / VPC_EIP / CES` 7 项只读探针全绿与 `matchedProjectId` 非空。
   3. 在总览页费用看板确认 ADMIN **华为云账户可用余额** 三态展示正常（已授权 BSS 则显示实时余额，未授权则明确提示缺少 `BSS ReadOnlyAccess`）。
   4. 点击 **纳管云端资源 → 启动异步一键纳管**，观察 `Wave 1-4` 进度条与 8 类资源逐项明细（可幂等重复执行，重复触发返回 409 提示）。
   5. 进入 **系统管理 → 操作审计日志 → 云端调用日志**，筛选失败或目标服务记录，确认耗时、`X-Request-Id`（可一键复制）与凭证脱敏均正常。

---

## 6. Phase 11 ECS 全生命周期运维、EVS 快照与 IMS 私有镜像真机约束

1. **ECS 弹性变配、重启、重装/切换系统与密码重置前置条件**：
   - **弹性变配（`GET /resize-flavors` + `POST /resize`）**：仅限 `STOPPED` 实例；通过 `ListResizeFlavors` 与 BSS/参考价目录计算每小时/每月差价，提交前使用用户配额行锁校验升配差额，真机作业失败时保留并回滚实例原规格与 `previousStatus`。
   - **软/硬重启（`POST /reboot`）**：仅限 `RUNNING` 实例；支持 `SOFT` 与 `HARD` 两种模式（硬重启在控制台触发二次风险确认弹窗）。
   - **重装/切换系统（`POST /reinstall-os` / `POST /change-os`）**：仅限 `STOPPED` 实例；切换镜像强制校验当前系统盘容量 ≥ 目标镜像 `minDiskGb`，且支持保留密钥对或重设登录凭证及 Cloud-Init 注入。
   - **重置密码（`POST /reset-password`）**：仅限 `STOPPED` 实例，校验 8–26 位且包含大小写字母/数字/特殊符号至少三类；真机实例操作系统内须已安装华为云 `CloudResetPwdAgent` 插件方可在云端注入生效。

2. **EVS 在线/离线扩容与快照灾备约束**：
   - **云硬盘扩容（`POST /api/v1/evs/{id}/resize`）**：支持 `AVAILABLE`（离线）与 `IN_USE`（在线）扩容并校验用户 `max_evs_gb` 剩余配额；容量扩张在华为云侧完成后，对于 `IN_USE` 数据盘，控制台会弹出客户机内扩展分区与文件系统命令指引（如 `growpart` + `resize2fs` / `xfs_growfs`）。
   - **快照创建与回滚（`POST /api/v1/evs/{volumeId}/snapshots` & `rollback`）**：允许对已挂载 (`IN_USE`) 云盘自动携带 `force=true` 制作快照；执行快照回滚前**必须先将云盘从 ECS 卸载为 `AVAILABLE`**，平台在 `IN_USE` 状态下直接拒绝回滚并返回 `409`。

3. **IMS 私有镜像制作与克隆建机闭环**：
   - **关机一致性制镜（`POST /api/v1/images/private`）**：仅允许从 `STOPPED` 状态云主机制作私有镜像，真机调用 `ImsClient.createImage` 并轮询 IMS `ShowJob` 解析产出 `image_id`，自动继承源实例系统盘容量作为 `minDiskGb`。
   - **克隆建机与删除门禁**：通过 `/images/private` 点击 **克隆建机** 可跳转至 `/ecs?createFromPrivateImageId=<id>` 并自动拉起向导、切入「我的私有镜像」且自动将系统盘滑块下限抬高至 `Math.max(40, minDiskGb)`；存在制作中或基于该镜像创建/重装中的 ECS 时禁止删除对应私有镜像。
