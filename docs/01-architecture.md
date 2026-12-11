# 系统总体架构设计

## 1. 平台定位与 B/S 分层架构

本平台面向高校云计算实训与中小团队轻量上云场景，基于前后端分离的 B/S 架构实现“轻量管控、权限隔离与防超支”的华为云 IaaS 资源管控平台。普通用户无需持有公有云 AK/SK，由平台后端统一以最小权限 IAM 子账号凭证代理调用华为云 OpenAPI。

```mermaid
flowchart TB
    subgraph Client["前端展示层 (Vue 3 + Element Plus + ECharts)"]
        UI["Web 控制台 (总览 / ECS / EVS&OBS / 网络 / 监控告警 / 系统管理)"]
        Router["Vue Router + Pinia + Axios 拦截器"]
    end

    subgraph Gateway["后端接入与控制层 (Spring Boot 3.3.5)"]
        AuthFilter["JWT 鉴权与 RBAC 权限拦截"]
        AuditAOP["操作审计切面 (sys_audit_log)"]
        Controllers["RESTful API 控制器 (/api/v1/**)"]
    end

    subgraph Service["核心业务与防超支管控层"]
        QuotaSvc["配额预校验与定时自动关机调度"]
        AsyncSvc["异步任务执行器 (@Async) + 状态轮询"]
        CloudAdapter["华为云策略抽象层 (cloud.mode=mock|huaweicloud)"]
    end

    subgraph Data["数据持久化与缓存层"]
        MySQL[("MySQL 8.0\n资源元数据 / 配额 / 审计 / 告警")]
        Redis[("Redis 7\nToken / 资源列表缓存 / 异步任务进度")]
    end

    subgraph HuaweiCloud["华为云 IaaS 服务 (或本地 Mock 引擎)"]
        ECS["ECS 弹性云服务器"]
        EVS["EVS 云硬盘"]
        OBS["OBS 对象存储"]
        NET["VPC / 子网 / 安全组 / EIP"]
        CES["CES 云监控"]
    end

    UI --> Router --> AuthFilter --> Controllers
    Controllers --> AuditAOP
    Controllers --> QuotaSvc --> CloudAdapter
    Controllers --> AsyncSvc --> CloudAdapter
    Service --> MySQL
    Service --> Redis
    CloudAdapter --> ECS & EVS & OBS & NET & CES
```

## 2. 五大核心功能模块划分

1. **用户认证与审计模块**
   - 账号登录（JWT + Redis Token 会话）、基于角色的访问控制（`ADMIN` / `USER`）。
   - 全量关键变更操作通过 Spring AOP 自动写入 `sys_audit_log`（操作人、模块、动作、参数摘要、响应码、耗时、IP）。
2. **云主机与防超支管控模块（ECS）**
   - 支持 ECS 创建、开机、关机、重启、重置密码、删除。
   - 创建与删除等耗时操作通过 `@Async` + `cloud_async_task` + Redis 进度缓存实现异步处理，前端定时轮询状态。
   - 引入用户级配额限制（实例数、vCPU、内存）与定时自动关机策略，降低闲置计费风险。
3. **存储管理模块（EVS & OBS）**
   - EVS 云硬盘的创建、挂载到 ECS、卸载与删除（受用户 EVS 数量与总容量配额约束）。
   - OBS 对象存储桶创建/查询/删除，以及桶内文件的上传、下载、列表查询与删除。
4. **网络管理模块（VPC / 子网 / 安全组 / EIP）**
   - VPC 与子网的查询与创建。
   - 安全组及入/出方向规则（协议、端口范围、远端 CIDR、允许/拒绝策略）管理。
   - 弹性公网 IP（EIP）申请、绑定/解绑 ECS 与释放。
5. **监控与告警可视化模块（CES）**
   - 采集并展示云主机 CPU 使用率、磁盘读写速率、网络流入/流出带宽等核心指标（ECharts 动态折线图）。
   - 支持自定义站内告警规则阈值，触发后生成站内告警记录（`monitor_alert_record`）并支持已读标记。

## 3. 核心业务时序图

### 3.1 RBAC 鉴权与配额预校验 + ECS 异步创建与状态轮询

```mermaid
sequenceDiagram
    actor U as 普通用户 (Frontend)
    participant API as EcsController
    participant RBAC as JWT/RBAC 拦截器
    participant Quota as QuotaService
    participant DB as MySQL
    participant Redis as Redis
    participant Async as AsyncTaskWorker
    participant Cloud as CloudEcsClient (Mock/Huawei)

    U->>API: POST /api/v1/ecs/instances (Authorization: Bearer token)
    API->>RBAC: 校验 Token 与 ecs:manage 权限
    RBAC-->>API: 鉴权通过 (userId)
    API->>Quota: 校验用户 ECS 数量/vCPU/内存配额
    Quota->>DB: 查询 user_quota 与已用资源
    alt 超出配额
        Quota-->>API: 抛出 409 QUOTA_EXCEEDED
        API-->>U: 409 配额不足
    else 配额充足
        API->>DB: 插入 cloud_ecs_instance(CREATING) & cloud_async_task(PENDING)
        API->>Redis: 写入 task:{taskNo} 初始进度
        API->>Async: 提交异步创建任务
        API-->>U: 200 返回 taskNo 与初始实例记录
        Async->>Cloud: 调用 createInstance()
        Cloud-->>Async: 返回 cloudInstanceId & 状态
        Async->>DB: 更新实例为 RUNNING，任务为 SUCCESS
        Async->>Redis: 更新 task:{taskNo} 状态 & 清理列表缓存
        loop 前端定时轮询 (每 2s)
            U->>API: GET /api/v1/tasks/{taskNo}
            API->>Redis: 优先读取任务进度 (未命中回源 MySQL)
            API-->>U: 返回任务状态 RUNNING / SUCCESS
        end
    end
```

## 4. `cloud.mode` 策略抽象说明

后端在 `com.biyelunwen.iaas.cloud` 包下定义 5 个核心云服务接口：
- `CloudEcsClient`
- `CloudEvsClient`
- `CloudObsClient`
- `CloudNetworkClient`
- `CloudCesClient`

每个接口均提供两套 Spring Bean 实现，通过 `@ConditionalOnProperty(prefix = "cloud", name = "mode", ...)` 动态装配：
- **`mock` 模式**（`havingValue = "mock"`, `matchIfMissing = true`）：本地确定性模拟华为云资源生命周期与监控曲线，无需真实公有云账号或公网即可完成开发、自动化测试与局部压测。
- **`huaweicloud` 模式**（`havingValue = "huaweicloud"`）：通过 `CloudProperties` 注入 IAM 子账号 AK/SK、Project ID、Region 与 OBS Endpoint，调用华为云官方 Java SDK 执行真实云资源操作。
