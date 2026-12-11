# 数据库 E-R 设计与表结构字典

本文档与 [schema.sql](../sql/schema.sql) 保持严格 1:1 一致（MySQL 8.0 / `utf8mb4` / `InnoDB`）。

## 1. 全局实体关系图 (E-R Diagram)

```mermaid
erDiagram
    sys_role ||--o{ sys_user : "has users"
    sys_role ||--o{ sys_role_permission : "grants"
    sys_permission ||--o{ sys_role_permission : "assigned to"
    sys_user ||--o| user_quota : "owns quota"
    sys_user ||--o{ user_quota_request : "submits quota req"
    sys_user ||--o{ sys_audit_log : "generates"
    sys_user ||--o{ cloud_ecs_instance : "owns"
    sys_user ||--o{ cloud_keypair : "owns"
    sys_user ||--o{ cloud_async_task : "submits"
    sys_user ||--o{ cloud_evs_volume : "owns"
    sys_user ||--o{ cloud_obs_bucket : "owns"
    sys_user ||--o{ cloud_vpc : "owns"
    sys_user ||--o{ cloud_security_group : "owns"
    sys_user ||--o{ cloud_eip : "owns"
    sys_user ||--o{ monitor_alert_rule : "configures"
    sys_user ||--o{ monitor_alert_record : "receives"

    cloud_vpc ||--o{ cloud_subnet : "contains"
    cloud_vpc ||--o{ cloud_ecs_instance : "hosts"
    cloud_subnet ||--o{ cloud_ecs_instance : "assigns ip"
    cloud_security_group ||--o{ cloud_security_group_rule : "contains"
    cloud_security_group ||--o{ cloud_ecs_instance : "protects"
    cloud_keypair ||--o{ cloud_ecs_instance : "authenticates"
    cloud_ecs_instance ||--o{ cloud_evs_volume : "attaches"
    cloud_ecs_instance ||--o| cloud_eip : "binds"
    cloud_ecs_instance ||--o{ cloud_private_image : "creates image"
    cloud_evs_volume ||--o{ cloud_evs_snapshot : "snapshots"
    cloud_evs_volume ||--o| cloud_snapshot_policy : "schedules"
    sys_user ||--o{ cloud_evs_snapshot : "owns"
    sys_user ||--o{ cloud_snapshot_policy : "owns"
    sys_user ||--o{ cloud_private_image : "owns"
    cloud_ecs_instance ||--o{ monitor_alert_rule : "monitored by"
    monitor_alert_rule ||--o{ monitor_alert_record : "triggers"
    cloud_obs_bucket ||--o{ cloud_obs_object : "stores"
```

## 2. 核心数据表清单

### 2.1 认证、RBAC 与审计模块
| 表名 | 说明 | 关键字段 / 索引 |
| --- | --- | --- |
| `sys_role` | 系统角色表 | `uk_sys_role_code(role_code)` (`ADMIN`, `USER`) |
| `sys_permission` | 权限字典表 | `uk_sys_perm_code(perm_code)`, `module` |
| `sys_role_permission` | 角色权限关联表 | `uk_role_perm(role_id, permission_id)` |
| `sys_user` | 系统用户表 | `uk_sys_user_username(username)`, `role_id`, `status` |
| `sys_audit_log` | 操作审计日志表 | `idx_audit_user_id`, `idx_audit_module`, `idx_audit_created_at` |

### 2.2 配额、云主机、密钥对与异步任务模块
| 表名 | 说明 | 关键字段 / 索引 |
| --- | --- | --- |
| `user_quota` | 用户资源配额表 | `uk_user_quota_user_id(user_id)`, `max_ecs_count`, `max_vcpu`, `max_memory_gb`, `max_evs_count`, `max_evs_gb`, `max_obs_buckets`, `max_eip_count` |
| `user_quota_request` | 用户配额扩容申请表 | `idx_quota_req_user_status(user_id, status)`, `idx_quota_req_status_created(status, created_at)`, `reviewer_id` |
| `cloud_ecs_instance` | 云主机实例表 | `uk_ecs_cloud_id(cloud_instance_id)`, `status`, `auth_type`, `keypair_id`, `security_group_id`, `deletion_protection`, `user_data_template`, `tags_json`, `system_disk_gb`, `system_disk_type`, `auto_shutdown_enabled`, `auto_shutdown_at`, `lease_expire_at`, `lease_action`, `last_started_at`, `saved_idle_hours` |
| `cloud_keypair` | SSH 密钥对表 | `uk_keypair_user_name(user_id, name)`, `idx_keypair_user(user_id)`, `algorithm`, `public_key`, `fingerprint` |
| `cloud_private_image` | IMS 私有镜像表 (Phase 11C) | `uk_private_image_cloud_id(cloud_image_id)`, `idx_private_image_user(user_id)`, `idx_private_image_source_ecs(source_ecs_id)`, `source_ecs_name`, `os_type`, `min_disk_gb`, `size_mb`, `status` |
| `cloud_async_task` | 云资源异步任务表 | `uk_async_task_no(task_no)`, `resource_type`, `action`, `status`, `progress` |

### 2.3 存储管理模块 (EVS & OBS)
| 表名 | 说明 | 关键字段 / 索引 |
| --- | --- | --- |
| `cloud_evs_volume` | EVS 云硬盘表 | `uk_evs_cloud_id(cloud_volume_id)`, `size_gb`, `status`, `attached_ecs_id` |
| `cloud_evs_snapshot` | EVS 云硬盘快照表 (Phase 11B) | `uk_evs_snapshot_cloud_id(cloud_snapshot_id)`, `idx_evs_snapshot_user(user_id)`, `idx_evs_snapshot_volume(volume_id)`, `size_gb`, `status` |
| `cloud_snapshot_policy` | EVS 自动快照策略表 (Phase 13A) | `uk_snapshot_policy_volume(volume_id)`, `idx_snapshot_policy_user(user_id)`, `idx_snapshot_policy_enabled(enabled)`, `frequency`, `day_of_week`, `run_hour`, `max_retain_count`, `enabled`, `last_run_at`, `last_run_status`, `last_run_message` |
| `cloud_obs_bucket` | OBS 存储桶表 | `uk_obs_bucket_name(bucket_name)`, `storage_class`, `acl` |
| `cloud_obs_object` | OBS 对象文件表 | `uk_obs_bucket_key(bucket_id, object_key)`, `size_bytes`, `storage_path` |

### 2.4 网络管理模块 (VPC / 子网 / 安全组 / EIP)
| 表名 | 说明 | 关键字段 / 索引 |
| --- | --- | --- |
| `cloud_vpc` | 虚拟私有云表 | `uk_vpc_cloud_id(cloud_vpc_id)`, `cidr_block`, `status` |
| `cloud_subnet` | 子网表 | `uk_subnet_cloud_id(cloud_subnet_id)`, `vpc_id`, `cidr_block`, `gateway_ip` |
| `cloud_security_group` | 安全组表 | `uk_sg_cloud_id(cloud_sg_id)`, `vpc_id` |
| `cloud_security_group_rule` | 安全组规则表 | `uk_sg_rule_cloud_id(cloud_rule_id)`, `direction`, `protocol`, `port_range`, `remote_ip_prefix` |
| `cloud_eip` | 弹性公网 IP 表 | `uk_eip_cloud_id(cloud_eip_id)`, `public_ip`, `bandwidth_mbps`, `bound_ecs_id` |

### 2.5 监控与站内告警模块 (CES)
| 表名 | 说明 | 关键字段 / 索引 |
| --- | --- | --- |
| `monitor_alert_rule` | 告警规则表 | `ecs_id`, `metric_name`, `comparison_operator`, `threshold_value`, `enabled` |
| `monitor_alert_record` | 站内告警记录表 | `idx_alert_rec_user_read(user_id, is_read)`, `alert_level`, `handle_status`, `handled_by`, `handle_note`, `handled_at`, `triggered_at` |

### 2.6 云端 OpenAPI 调用可观测性模块 (Phase 10A)
| 表名 | 说明 | 关键字段 / 索引 |
| --- | --- | --- |
| `cloud_api_log` | 华为云统一 OpenAPI 调用与排障日志表（14 天 / 50,000 行自动保留清理，敏感凭证脱敏） | `service_name`, `operation`, `region`, `cloud_mode`, `success`, `http_status`, `error_code`, `error_category`, `error_message`, `request_id`, `retry_count`, `latency_ms`, `triggered_by`, `created_at`；索引：`idx_cloud_api_log_created(created_at)`, `idx_cloud_api_log_service_status(service_name, success)`, `idx_cloud_api_log_req_id(request_id)` |
