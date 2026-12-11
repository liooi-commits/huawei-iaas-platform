# 前后端 RESTful API 契约规范

## 1. 全局约定

- **基础路径**：`/api/v1`
- **认证请求头**：`Authorization: Bearer <jwt_token>`（除 `/api/v1/health` 与 `/api/v1/auth/login` 外均需携带）
- **统一响应结构** (`Result<T>`)：

```json
{
  "code": 200,
  "message": "ok",
  "data": {},
  "timestamp": 1764048500000
}
```

- **统一分页结构** (`PageResult<T>`)：

```json
{
  "records": [],
  "total": 0,
  "pageNum": 1,
  "pageSize": 10
}
```

- **标准业务错误码**：
  - `200`：成功
  - `400`：请求参数校验失败或业务参数非法
  - `401`：未登录或 Token 过期/无效
  - `403`：无权访问（RBAC 权限不足或跨用户越权）
  - `404`：目标资源不存在
  - `409`：资源状态冲突或超出用户配额 (`QUOTA_EXCEEDED`)
  - `429`：请求过于频繁或触发限流
  - `500`：平台内部服务异常
  - `502`：华为云 OpenAPI / SDK 上游调用异常（经 `HuaweiCloudErrorTranslator` 统一翻译 AK/SK 鉴权、IAM 权限、Project/Region 不匹配、限流与库存提示）

## 2. 接口清单（按五大模块划分）

### 2.0 健康检查与系统状态
| Method | Path | 说明 | 权限 |
| --- | --- | --- | --- |
| `GET` | `/api/v1/health` | 服务健康检查与当前 `cloudMode` | 公开 |
| `GET` | `/api/v1/system/cloud-regions` | 查询华为云可用地域与 Project ID 解析状态列表（`regionId`, `displayName`, `projectId`, `projectName`, `projectSource`: `CONFIGURED\|IAM_AUTO_DISCOVERED\|UNAVAILABLE`, `active`, `available`） | 已登录 |
| `POST` | `/api/v1/system/cloud-connectivity` | 对接真云只读探测 `IAM`/`ECS`/`IMS`/`EVS`/`OBS`/`VPC_EIP`/`CES` 7 项服务连通性、凭证诊断分类与 IAM 项目发现元数据（`discoveredProjectCount`, `matchedProjectId`, `availableRegions`, `projectIdSource`，不回显 AK/SK） | `ADMIN` |
| `POST` | `/api/v1/system/cloud-sync` | 按 4-Wave 拓扑依赖（`KEYPAIR,VPC,OBS` → `SUBNET,SECURITY_GROUP` → `ECS` → `EVS,EIP`）带分布锁（并发返回 `409`）与分页熔断（100 页）同步华为云存量资源至本地库 | `ADMIN` |
| `POST` | `/api/v1/system/cloud-sync/async` | 触发异步 4-Wave 云资源纳管同步并立即返回 `CloudSyncTaskVO`（`taskId`, `status=RUNNING`, `progressPercent`, `currentWave`, `details[]`；锁冲突返回 `409`） | `ADMIN` |
| `GET` | `/api/v1/system/cloud-sync/{taskId}` | 轮询异步云资源纳管同步任务进度与逐类成败明细（优先读 Redis，终态为 `COMPLETED\|PARTIAL_SUCCESS\|FAILED`；不存在返回 `404`） | `ADMIN` |
| `GET` | `/api/v1/system/cloud-api-logs` | 分页检索统一华为云 API 调用与排障日志（支持 `pageNum`, `pageSize`, `serviceName`, `success`, `keyword`, `startTime`, `endTime`，含 `X-Request-Id`、`retryCount`、`errorCategory`） | `ADMIN` |

### 2.1 用户认证、RBAC、配额与审计
| Method | Path | 说明 | 权限 |
| --- | --- | --- | --- |
| `POST` | `/api/v1/auth/login` | 账号登录签发 JWT 并写入 Redis 会话 | 公开 |
| `POST` | `/api/v1/auth/logout` | 退出登录并失效 Redis Token | 已登录 |
| `GET` | `/api/v1/auth/me` | 获取当前用户信息、角色权限与个人配额摘要 | 已登录 |
| `GET` | `/api/v1/users` | 分页查询用户列表（支持 keyword / roleCode / status 过滤） | `ADMIN` |
| `POST` | `/api/v1/users` | 新增用户并自动初始化默认配额 | `ADMIN` |
| `PUT` | `/api/v1/users/{id}` | 修改用户信息、角色或启用状态 | `ADMIN` |
| `PUT` | `/api/v1/users/{id}/reset-password` | 管理员重置用户密码 | `ADMIN` |
| `GET` | `/api/v1/quotas/me` | 查询当前登录用户配额与已使用量 | 已登录 |
| `GET` | `/api/v1/quotas` | 分页查询全平台用户配额列表 | `ADMIN` |
| `PUT` | `/api/v1/quotas/{userId}` | 调整指定用户资源配额与自动关机策略 | `ADMIN` |
| `GET` | `/api/v1/audit-logs` | 分页查询操作审计日志（`ADMIN` 查看全部，`USER` 仅看本人） | 已登录 |

### 2.2 云主机 ECS 与异步任务、防超支管控
| Method | Path | 说明 | 权限 |
| --- | --- | --- | --- |
| `GET` | `/api/v1/ecs` | 分页查询云主机列表（支持 Redis 缓存、`forceRefresh` 与 `tagKey`/`tagValue` 标签筛选） | `ecs:view` |
| `GET` | `/api/v1/ecs/{id}` | 查询单个云主机详情 | `ecs:view` |
| `GET` | `/api/v1/ecs/{id}/overview` | 聚合云主机全景详情（实例信息、VPC/子网、安全组及风险规则、挂载盘、EIP、SSH 诊断、近期告警与审计日志） | `ecs:view` |
| `GET` | `/api/v1/ecs/specs` | 获取预设与自定义 CPU/内存/系统盘/租约规格目录（`leasePresets=[2,6,12,24,72,168]`、角色上限 `168`/`720`）、可用区、镜像列表（真云调 IMS / Redis 缓存 300s，支持 `forceRefresh=true`）与官方规格映射 | 已登录 |
| `POST` | `/api/v1/ecs` | 创建云主机（支持公共镜像 `imageId` 或私有镜像 `privateImageId` 克隆建机、`KEYPAIR`/`PASSWORD` 登录、`availabilityZone`、VPC/子网/安全组装配与默认网络、自动绑定 EIP、删除保护、Cloud-Init、标签、租约 TTL 及 `systemDiskGb >= minDiskGb` 校验） | `ecs:manage` |
| `POST` | `/api/v1/ecs/batch-action` | 批量执行云主机操作（`START` / `STOP` / `SET_AUTO_SHUTDOWN`，返回逐台成败明细） | `ecs:manage` |
| `POST` | `/api/v1/ecs/{id}/start` | 启动云主机 | `ecs:manage` |
| `POST` | `/api/v1/ecs/{id}/stop` | 关闭云主机 | `ecs:manage` |
| `GET` | `/api/v1/ecs/{id}/resize-flavors` | 查询可选变配目标规格与实时 BSS/参考费用差额（`hourlyDiff`/`monthlyDiff`、`quotaAllowed`） | `ecs:view` |
| `POST` | `/api/v1/ecs/{id}/resize` | 弹性变配云主机规格（仅限 `STOPPED` 实例，配额原子锁校验，异常自动回滚状态） | `ecs:manage` |
| `POST` | `/api/v1/ecs/{id}/reboot` | 重启云主机（支持 `type: SOFT\|HARD`，仅限 `RUNNING` 实例，真机调 `BatchRebootServers`） | `ecs:manage` |
| `POST` | `/api/v1/ecs/{id}/reinstall-os` | 重装原操作系统（保留原镜像，仅限 `STOPPED`，支持密钥对/密码及可选 Cloud-Init） | `ecs:manage` |
| `POST` | `/api/v1/ecs/{id}/change-os` | 切换操作系统镜像（校验目标镜像 `minDiskGb` 下限，仅限 `STOPPED` 实例） | `ecs:manage` |
| `POST` | `/api/v1/ecs/{id}/sync-status` | 主动校准云端与本地实例状态漂移（`drifted` 标记与缓存清理） | `ecs:manage` |
| `POST` | `/api/v1/ecs/{id}/reset-password` | 重置云主机密码（仅限 `STOPPED` 实例、8–26 位含 3 类以上字符复杂度校验，依赖 `CloudResetPwdAgent`，审计自动脱敏） | `ecs:manage` |
| `PUT` | `/api/v1/ecs/{id}/auto-shutdown` | 配置定时自动关机策略（`autoShutdownEnabled` / `autoShutdownHour`） | `ecs:manage` |
| `PUT` | `/api/v1/ecs/{id}/lease` | 设置/续期/清除租约（`permanent=true`、快速续期 `extendHours` 或重设 `leaseHours>=1`；严禁 `0` 小时；普通用户上限 168h / 管理员 720h） | `ecs:manage` |
| `POST` | `/api/v1/ecs/{id}/lease/renew` | 快捷续期租约（`{ extendHours, leaseAction? }`，从当前未过期到期时间向后累加或从当前时间起算） | `ecs:manage` |
| `PUT` | `/api/v1/ecs/{id}/tags` | 更新云主机自定义标签（最多 10 组键值标签） | `ecs:manage` |
| `PUT` | `/api/v1/ecs/{id}/deletion-protection` | 开关云主机删除保护开关（开启时禁止删除并返回 `409`） | `ecs:manage` |
| `GET` | `/api/v1/ecs/{id}/connect-guide` | 获取 SSH 连接命令与三项前置诊断检查（运行状态/公网 EIP/安全组 TCP 22） | `ecs:view` |
| `POST` | `/api/v1/ecs/{id}/remote-console` | 获取 Web VNC (`noVNC`) 远程交互控制台地址（仅限 `RUNNING` 实例，真机调用 `ShowServerRemoteConsole`） | `ecs:manage` |
| `DELETE` | `/api/v1/ecs/{id}` | 删除云主机（异步任务，开启删除保护时返回 `409`） | `ecs:manage` |
| `GET` | `/api/v1/keypairs` | 查询 SSH 密钥对列表（含活跃绑定 ECS 数量，不返回私钥） | `ecs:view` |
| `POST` | `/api/v1/keypairs` | 生成 RSA-2048 密钥对并返回一次性下载私钥 PEM（审计自动脱敏） | `ecs:manage` |
| `POST` | `/api/v1/keypairs/import` | 导入外部 OpenSSH 公钥（校验算法与计算 `SHA256:` 指纹） | `ecs:manage` |
| `DELETE` | `/api/v1/keypairs/{id}` | 删除 SSH 密钥对（跨用户返回 `403`） | `ecs:manage` |
| `GET` | `/api/v1/images/private` | 查询私有镜像列表（按 RBAC 过滤，管理员可见全部及 `ownerUsername`） | `ecs:view` |
| `POST` | `/api/v1/images/private` | 从已关机 (`STOPPED`) ECS 创建私有镜像（真机调 IMS `CreateImage` + `ShowJob`，自动继承源盘 `minDiskGb`） | `ecs:manage` |
| `DELETE` | `/api/v1/images/private/{id}` | 删除私有镜像（制作中或存在基于该镜像创建/重装中的 ECS 时返回 `409`） | `ecs:manage` |
| `GET` | `/api/v1/tasks/{taskId}` | 轮询异步任务状态（优先读取 Redis，未命中回源 DB） | `ecs:view` |
| `GET` | `/api/v1/tasks` | 分页查询异步任务列表（按 RBAC 过滤） | `ecs:view` |

### 2.3 存储管理（EVS 云硬盘 & OBS 对象存储）
| Method | Path | 说明 | 权限 |
| --- | --- | --- | --- |
| `GET` | `/api/v1/evs` | 分页查询云硬盘列表（含挂载 ECS 名称） | `evs:manage` |
| `POST` | `/api/v1/evs` | 创建云硬盘（校验 EVS 容量配额） | `evs:manage` |
| `POST` | `/api/v1/evs/{id}/attach` | 挂载云硬盘到指定 ECS | `evs:manage` |
| `POST` | `/api/v1/evs/{id}/detach` | 卸载云硬盘 | `evs:manage` |
| `POST` | `/api/v1/evs/{id}/resize` | 扩容云硬盘（支持 `AVAILABLE` 离线扩容与 `IN_USE` 在线扩容，增量扣减 `max_evs_gb` 配额并返回客户机分区扩容指令 `osResizeHint`） | `evs:manage` |
| `DELETE` | `/api/v1/evs/{id}` | 删除云硬盘（需先卸载且不存在关联快照） | `evs:manage` |
| `GET` | `/api/v1/evs/snapshots` | 查询云硬盘快照列表（支持按 `volumeId` 过滤，按 RBAC 隔离） | `evs:manage` |
| `POST` | `/api/v1/evs/{volumeId}/snapshots` | 创建云硬盘快照（源盘 `IN_USE` 时自动传 `force=true` 执行在线一致性快照） | `evs:manage` |
| `POST` | `/api/v1/evs/snapshots/{snapshotId}/rollback` | 从快照回滚云硬盘（严格要求源云硬盘为 `AVAILABLE` 未挂载状态，否则返回 `409`） | `evs:manage` |
| `DELETE` | `/api/v1/evs/snapshots/{snapshotId}` | 删除指定云硬盘快照 | `evs:manage` |
| `GET` | `/api/v1/evs/snapshot-policies` | 查询自动快照策略列表（附带绑定云盘规格与当前快照数量） | `evs:manage` |
| `POST` | `/api/v1/evs/{volumeId}/snapshot-policy` | 新增或更新指定云硬盘自动快照策略（`DAILY`/`WEEKLY`、保留上限 `1..30`） | `evs:manage` |
| `PUT` | `/api/v1/evs/snapshot-policies/{policyId}/toggle` | 启停自动快照策略 | `evs:manage` |
| `DELETE` | `/api/v1/evs/snapshot-policies/{policyId}` | 删除自动快照策略 | `evs:manage` |
| `POST` | `/api/v1/evs/snapshot-policies/{policyId}/run-now` | 立即执行自动快照并按 `maxRetainCount` 轮转清理最旧超额快照 | `evs:manage` |
| `GET` | `/api/v1/obs/buckets` | 查询 OBS 存储桶列表（含实时对象数与总大小） | `obs:manage` |
| `POST` | `/api/v1/obs/buckets` | 创建 OBS 存储桶 | `obs:manage` |
| `DELETE` | `/api/v1/obs/buckets/{bucketId}` | 删除 OBS 存储桶（仅允许空桶） | `obs:manage` |
| `GET` | `/api/v1/obs/buckets/{bucketId}/objects` | 分页查询桶内对象列表 | `obs:manage` |
| `POST` | `/api/v1/obs/buckets/{bucketId}/objects/upload` | 上传文件到存储桶 (`multipart/form-data`) | `obs:manage` |
| `GET` | `/api/v1/obs/buckets/{bucketId}/objects/{objectId}/download` | 下载指定对象文件流 | `obs:manage` |
| `POST` | `/api/v1/obs/buckets/{bucketId}/objects/{objectId}/presign` | 生成有时效签名分享下载链接（默认 900 秒，Mock 使用 HMAC-SHA256，真机调用 `ObsClient.createTemporarySignature`） | `obs:manage` |
| `GET` | `/api/v1/obs/public/presigned` | 通过校验签名与过期时间的临时分享链接免登录下载对象 | 公开（签名校验） |
| `DELETE` | `/api/v1/obs/buckets/{bucketId}/objects/{objectId}` | 删除指定对象文件 | `obs:manage` |

### 2.4 网络管理（VPC / 子网 / 安全组 / EIP）
| Method | Path | 说明 | 权限 |
| --- | --- | --- | --- |
| `GET` | `/api/v1/network/vpcs` | 查询 VPC 列表（含子网数量） | `network:manage` |
| `POST` | `/api/v1/network/vpcs` | 创建 VPC（校验 RFC 1918 私网 CIDR） | `network:manage` |
| `DELETE` | `/api/v1/network/vpcs/{id}` | 删除 VPC（存在活跃子网时拒绝） | `network:manage` |
| `GET` | `/api/v1/network/subnets` | 查询子网列表（支持按 `vpcId` 过滤） | `network:manage` |
| `POST` | `/api/v1/network/subnets` | 创建子网（校验归属 VPC CIDR、无重叠与合法网关） | `network:manage` |
| `DELETE` | `/api/v1/network/subnets/{id}` | 删除子网 | `network:manage` |
| `GET` | `/api/v1/network/security-groups` | 查询安全组列表（含规则数量与高危规则统计 `highRiskRuleCount`） | `network:manage` |
| `GET` | `/api/v1/network/security-groups/rule-templates` | 获取常用安全组规则预设模板（SSH/HTTP/HTTPS/MySQL/Redis/RDP/ICMP） | `network:manage` |
| `POST` | `/api/v1/network/security-groups` | 创建安全组 | `network:manage` |
| `DELETE` | `/api/v1/network/security-groups/{id}` | 删除安全组及关联规则 | `network:manage` |
| `GET` | `/api/v1/network/security-groups/{sgId}/rules` | 查询安全组规则列表（含 `riskLevel` 与 `riskMessage` 自动评估） | `network:manage` |
| `POST` | `/api/v1/network/security-groups/{sgId}/rules` | 新增安全组规则（校验方向/协议/端口/CIDR） | `network:manage` |
| `DELETE` | `/api/v1/network/security-groups/{sgId}/rules/{ruleId}` | 删除安全组规则 | `network:manage` |
| `GET` | `/api/v1/network/eips` | 分页查询 EIP 列表（含已绑定 ECS 名称与私网 IP） | `network:manage` |
| `POST` | `/api/v1/network/eips` | 申请 EIP（校验 `maxEipCount` 配额） | `network:manage` |
| `POST` | `/api/v1/network/eips/{id}/associate` | 绑定 EIP 到 ECS（同步更新 ECS 公网 IP 并清理缓存，别名 `/bind`） | `network:manage` |
| `POST` | `/api/v1/network/eips/{id}/disassociate` | 解绑 EIP（清理 ECS 公网 IP 与缓存，别名 `/unbind`） | `network:manage` |
| `DELETE` | `/api/v1/network/eips/{id}` | 释放 EIP（仅允许 `UNBOUND` 状态） | `network:manage` |

### 2.5 监控与站内告警（CES）
| Method | Path | 说明 | 权限 |
| --- | --- | --- | --- |
| `GET` | `/api/v1/monitor/ecs/{ecsId}/metrics` | 查询 ECS 5 项 CES 监控指标时序数据（严格按 `createdAt` 截断历史、支持 `range=15m\|1h\|6h\|24h` 与 `forceRefresh`，Redis 缓存 30s） | `monitor:manage` |
| `GET` | `/api/v1/monitor/ecs/{ecsId}/mock-load` | 查询 Mock 模式下当前生效的模拟负载档位（`NORMAL\|CPU_SPIKE\|DISK_IO_SPIKE\|NET_SPIKE`） | `monitor:manage` |
| `POST` | `/api/v1/monitor/ecs/{ecsId}/mock-load` | 显式注入 Mock 模拟负载并清理指标缓存（仅 `cloud.mode=mock` 可用） | `monitor:manage` |
| `GET` | `/api/v1/monitor/alert-rules` | 分页查询告警规则列表（支持按 `ecsId`/`metricName`/`enabled` 过滤） | `monitor:manage` |
| `POST` | `/api/v1/monitor/alert-rules` | 新增告警规则（校验指标、运算符、阈值与 ECS 归属） | `monitor:manage` |
| `PUT` | `/api/v1/monitor/alert-rules/{id}` | 更新告警规则 | `monitor:manage` |
| `PUT` | `/api/v1/monitor/alert-rules/{id}/toggle` | 启停告警规则 | `monitor:manage` |
| `DELETE` | `/api/v1/monitor/alert-rules/{id}` | 删除告警规则 | `monitor:manage` |
| `POST` | `/api/v1/monitor/alert-rules/evaluate` | 手动触发告警规则评估与冷却去重入库 | `monitor:manage` |
| `GET` | `/api/v1/monitor/alerts` | 分页查询站内告警记录（支持按 `status`/`isRead`/`severity`/`ecsId`/`handleStatus` 过滤） | `monitor:manage` |
| `GET` | `/api/v1/monitor/alerts/unread-count` | 查询当前未读告警数量 | `monitor:manage` |
| `PUT` | `/api/v1/monitor/alerts/{id}/read` | 标记单条告警记录已读 | `monitor:manage` |
| `PUT` | `/api/v1/monitor/alerts/read-all` | 全部标记告警记录已读 | `monitor:manage` |
| `PUT` | `/api/v1/monitor/alerts/{id}/handle` | 更新告警处置状态（`OPEN \| ACKNOWLEDGED \| RESOLVED` 与处置备注 `handleNote`） | `monitor:manage` |

### 2.6 成本估算、资源拓扑与配额审批工作流
| Method | Path | 说明 | 权限 |
| --- | --- | --- | --- |
| `POST` | `/api/v1/analytics/cost-estimate` | 实时计算自定义/官方规格的华为云兼容费用估算（时/日/月），返回透明计价来源字段：`pricingSource`（`HUAWEICLOUD_BSS` \| `LOCAL_REFERENCE`）、`pricingSourceLabel`、`pricingNote`、`fallbackReason`（仅真云 BSS 降级时非空） | 已登录 |
| `GET` | `/api/v1/analytics/cost-overview` | 查询当前账期小时/月估算费用及定时关机累计节省成本（按 RBAC 作用域），返回 `pricingSource`、`pricingSourceLabel`、`pricingNote`、`fallbackReason`（全量命中真云 BSS 时返回 `HUAWEICLOUD_BSS`，否则诚实标注 `LOCAL_REFERENCE` 及降级原因） | 已登录 |
| `GET` | `/api/v1/analytics/account-balance` | 查询华为云费用中心账户可用余额（严守三态契约：`status`: `AVAILABLE\|UNAVAILABLE\|PERMISSION_DENIED\|MOCK_MODE`；非 `AVAILABLE` 时 `availableAmount` 与 `currency` 严格为 `null`；仅缓存 `AVAILABLE` 300s） | `ADMIN` |
| `GET` | `/api/v1/analytics/topology` | 聚合 VPC/子网/ECS/EVS/EIP 关联拓扑与未读告警叠加态 | 已登录 |
| `POST` | `/api/v1/quota-requests` | 提交个人配额扩容申请（校验不可降级/不可空申/单挂起唯一性） | 已登录 |
| `GET` | `/api/v1/quota-requests` | 分页查询配额扩容申请列表（`USER` 看本人，`ADMIN` 看全局） | 已登录 |
| `GET` | `/api/v1/quota-requests/pending-count` | 查询待审批配额申请数量（`ADMIN` 全局，`USER` 本人） | 已登录 |
| `PUT` | `/api/v1/quota-requests/{id}/approve` | 管理员审批通过配额扩容申请并原子同步更新 `user_quota` | `ADMIN` |
| `PUT` | `/api/v1/quota-requests/{id}/reject` | 管理员驳回配额扩容申请（必须填写审批意见） | `ADMIN` |

### 2.7 安全与成本治理、企业级 CSV 导出 (Phase 12 & 13)
| Method | Path | 说明 | 权限 |
| --- | --- | --- | --- |
| `GET` | `/api/v1/governance/security-check` | 执行 5 项 SecOps 安全合规基线扫描（安全组高危端口/OBS 公网权限/ECS 删除保护/口令登录/长租未定时关机），返回 0–100 分、评级与 `fixRoute`（`USER` 仅扫描本人，`ADMIN` 支持 `?userId=`） | 已登录 |
| `GET` | `/api/v1/governance/waste-scan` | 执行 4 类 FinOps 闲置资源浪费扫描（`ORPHAN_EVS`/`IDLE_EIP`/`STOPPED_ECS`/`AGED_SNAPSHOT`），支持 `idleDays` / `snapshotIdleDays` 阈值，返回 `BigDecimal` 月/年浪费估算 | 已登录 |
| `GET` | `/api/v1/export/resources` | 导出云资源 CSV（`type=ecs\|evs\|eip`，含 UTF-8 BOM 与公式注入防护，`USER` 仅导出本人，`ADMIN` 全局） | 已登录 |
| `GET` | `/api/v1/export/audit-logs` | 导出平台操作审计日志 CSV（支持 `module`/`action` 过滤，含 UTF-8 BOM 与敏感字段脱敏） | `ADMIN` |
| `GET` | `/api/v1/export/cloud-api-logs` | 导出云端 OpenAPI 调用日志 CSV（支持 `serviceName`/`success` 过滤，含 UTF-8 BOM） | `ADMIN` |
