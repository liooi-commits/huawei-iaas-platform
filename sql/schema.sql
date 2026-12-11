-- Huawei Cloud Lightweight IaaS Management Platform
-- MySQL 8.0 Schema & Seed Data (utf8mb4, InnoDB)

CREATE DATABASE IF NOT EXISTS `huawei_iaas_platform`
  DEFAULT CHARACTER SET utf8mb4
  DEFAULT COLLATE utf8mb4_unicode_ci;

USE `huawei_iaas_platform`;

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

-- ============================================================
-- 1. Auth, RBAC & Audit Tables
-- ============================================================

CREATE TABLE IF NOT EXISTS `sys_role` (
  `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT 'Primary key',
  `role_code`   VARCHAR(32)  NOT NULL COMMENT 'Role code: ADMIN, USER',
  `role_name`   VARCHAR(64)  NOT NULL COMMENT 'Role display name',
  `description` VARCHAR(255) DEFAULT NULL COMMENT 'Role description',
  `created_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sys_role_code` (`role_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='System roles';

CREATE TABLE IF NOT EXISTS `sys_permission` (
  `id`         BIGINT       NOT NULL AUTO_INCREMENT COMMENT 'Primary key',
  `perm_code`  VARCHAR(64)  NOT NULL COMMENT 'Permission code e.g. ecs:create',
  `perm_name`  VARCHAR(64)  NOT NULL COMMENT 'Permission display name',
  `module`     VARCHAR(32)  NOT NULL COMMENT 'Module name',
  `created_at` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sys_perm_code` (`perm_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='System permissions';

CREATE TABLE IF NOT EXISTS `sys_role_permission` (
  `id`            BIGINT   NOT NULL AUTO_INCREMENT COMMENT 'Primary key',
  `role_id`       BIGINT   NOT NULL COMMENT 'FK to sys_role.id',
  `permission_id` BIGINT   NOT NULL COMMENT 'FK to sys_permission.id',
  `created_at`    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_role_perm` (`role_id`, `permission_id`),
  KEY `idx_srp_perm_id` (`permission_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Role-permission mapping';

CREATE TABLE IF NOT EXISTS `sys_user` (
  `id`            BIGINT       NOT NULL AUTO_INCREMENT COMMENT 'Primary key',
  `username`      VARCHAR(64)  NOT NULL COMMENT 'Login username',
  `password_hash` VARCHAR(128) NOT NULL COMMENT 'BCrypt password hash',
  `nickname`      VARCHAR(64)  NOT NULL COMMENT 'Display name',
  `email`         VARCHAR(128) DEFAULT NULL COMMENT 'Email address',
  `role_id`       BIGINT       NOT NULL COMMENT 'FK to sys_role.id',
  `status`        TINYINT      NOT NULL DEFAULT 1 COMMENT '1=enabled, 0=disabled',
  `created_at`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sys_user_username` (`username`),
  KEY `idx_sys_user_role_id` (`role_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='System users';

CREATE TABLE IF NOT EXISTS `sys_audit_log` (
  `id`             BIGINT        NOT NULL AUTO_INCREMENT COMMENT 'Primary key',
  `user_id`        BIGINT        DEFAULT NULL COMMENT 'Operator user id',
  `username`       VARCHAR(64)   DEFAULT NULL COMMENT 'Operator username',
  `module`         VARCHAR(32)   NOT NULL COMMENT 'Module name',
  `action`         VARCHAR(64)   NOT NULL COMMENT 'Action name',
  `target_type`    VARCHAR(32)   DEFAULT NULL COMMENT 'Target resource type',
  `target_id`      VARCHAR(64)   DEFAULT NULL COMMENT 'Target resource identifier',
  `request_method` VARCHAR(16)   NOT NULL COMMENT 'HTTP method',
  `request_path`   VARCHAR(255)  NOT NULL COMMENT 'Request URI',
  `request_params` TEXT          DEFAULT NULL COMMENT 'Sanitized request payload',
  `status`         VARCHAR(16)   NOT NULL DEFAULT 'SUCCESS' COMMENT 'SUCCESS|FAIL',
  `response_code`  INT           NOT NULL DEFAULT 200 COMMENT 'Response status code',
  `error_message`  VARCHAR(512)  DEFAULT NULL COMMENT 'Error summary if failed',
  `client_ip`      VARCHAR(64)   DEFAULT NULL COMMENT 'Client IP address',
  `duration_ms`    BIGINT        NOT NULL DEFAULT 0 COMMENT 'Execution duration in ms',
  `created_at`     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_audit_user_id` (`user_id`),
  KEY `idx_audit_module` (`module`),
  KEY `idx_audit_status` (`status`),
  KEY `idx_audit_created_at` (`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Operation audit logs';

-- ============================================================
-- 2. Quota, ECS & Async Task Tables
-- ============================================================

CREATE TABLE IF NOT EXISTS `user_quota` (
  `id`              BIGINT   NOT NULL AUTO_INCREMENT COMMENT 'Primary key',
  `user_id`         BIGINT   NOT NULL COMMENT 'FK to sys_user.id',
  `max_ecs_count`   INT      NOT NULL DEFAULT 3 COMMENT 'Max ECS instances',
  `max_vcpu`        INT      NOT NULL DEFAULT 8 COMMENT 'Max total vCPUs',
  `max_memory_gb`   INT      NOT NULL DEFAULT 16 COMMENT 'Max total RAM in GB',
  `max_evs_count`   INT      NOT NULL DEFAULT 5 COMMENT 'Max EVS volumes',
  `max_evs_gb`      INT      NOT NULL DEFAULT 200 COMMENT 'Max total EVS capacity in GB',
  `max_obs_buckets`           INT      NOT NULL DEFAULT 3 COMMENT 'Max OBS buckets',
  `max_eip_count`             INT      NOT NULL DEFAULT 2 COMMENT 'Max EIPs',
  `default_auto_shutdown_hour` INT     NOT NULL DEFAULT 2 COMMENT 'Default auto-shutdown hours (0=disabled)',
  `created_at`                DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_user_quota_user_id` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Per-user resource quotas';

CREATE TABLE IF NOT EXISTS `user_quota_request` (
  `id`                      BIGINT       NOT NULL AUTO_INCREMENT COMMENT 'Primary key',
  `user_id`                 BIGINT       NOT NULL COMMENT 'Applicant user id',
  `requested_max_ecs_count` INT          NOT NULL COMMENT 'Requested max ECS instances',
  `requested_max_vcpu`      INT          NOT NULL COMMENT 'Requested max vCPUs',
  `requested_max_memory_gb` INT          NOT NULL COMMENT 'Requested max RAM in GB',
  `requested_max_evs_gb`    INT          NOT NULL COMMENT 'Requested max EVS capacity in GB',
  `requested_max_eip_count` INT          NOT NULL COMMENT 'Requested max EIPs',
  `reason`                  VARCHAR(500) NOT NULL COMMENT 'Applicant justification',
  `status`                  VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING|APPROVED|REJECTED',
  `reviewer_id`             BIGINT       DEFAULT NULL COMMENT 'Admin reviewer user id',
  `review_comment`          VARCHAR(500) DEFAULT NULL COMMENT 'Reviewer feedback comment',
  `reviewed_at`             DATETIME     DEFAULT NULL COMMENT 'Review timestamp',
  `created_at`              DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`              DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_quota_req_user_status` (`user_id`, `status`),
  KEY `idx_quota_req_status_created` (`status`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='User quota expansion requests';

CREATE TABLE IF NOT EXISTS `cloud_ecs_instance` (
  `id`                    BIGINT       NOT NULL AUTO_INCREMENT COMMENT 'Primary key',
  `user_id`               BIGINT       NOT NULL COMMENT 'Owner user id',
  `cloud_instance_id`     VARCHAR(64)  NOT NULL COMMENT 'Huawei Cloud ECS id or mock id',
  `instance_name`         VARCHAR(128) NOT NULL COMMENT 'Instance name',
  `region`                VARCHAR(32)  NOT NULL DEFAULT 'cn-north-4' COMMENT 'Huawei Cloud region',
  `flavor_id`             VARCHAR(64)  NOT NULL COMMENT 'Flavor ID e.g. s6.small.1 or custom-XcYg',
  `vcpu`                  INT          NOT NULL COMMENT 'vCPU count',
  `memory_gb`             INT          NOT NULL COMMENT 'Memory size in GB',
  `system_disk_gb`        INT          NOT NULL DEFAULT 40 COMMENT 'System disk size in GB (40-200)',
  `system_disk_type`      VARCHAR(16)  NOT NULL DEFAULT 'GPSSD' COMMENT 'GPSSD|SSD|SAS',
  `image_id`              VARCHAR(64)  NOT NULL COMMENT 'OS image ID',
  `vpc_id`                BIGINT       DEFAULT NULL COMMENT 'Local VPC table id',
  `subnet_id`             BIGINT       DEFAULT NULL COMMENT 'Local Subnet table id',
  `private_ip`            VARCHAR(64)  DEFAULT NULL COMMENT 'Private IPv4',
  `public_ip`             VARCHAR(64)  DEFAULT NULL COMMENT 'Bound EIP',
  `status`                VARCHAR(32)  NOT NULL DEFAULT 'CREATING' COMMENT 'CREATING|RUNNING|STOPPED|REBOOTING|DELETING|ERROR',
  `auto_shutdown_enabled` TINYINT      NOT NULL DEFAULT 1 COMMENT '1=enabled, 0=disabled',
  `auto_shutdown_hour`    INT          DEFAULT NULL COMMENT 'Scheduled auto-shutdown hour (0-23)',
  `auto_shutdown_at`      DATETIME     DEFAULT NULL COMMENT 'Scheduled auto-shutdown timestamp',
  `lease_expire_at`       DATETIME     DEFAULT NULL COMMENT 'Lease expiration timestamp (NULL=permanent)',
  `lease_action`          VARCHAR(16)  NOT NULL DEFAULT 'STOP' COMMENT 'STOP|DELETE on lease expiration',
  `last_started_at`       DATETIME     DEFAULT NULL COMMENT 'Last RUNNING start timestamp',
  `saved_idle_hours`      INT          NOT NULL DEFAULT 0 COMMENT 'Accumulated idle hours saved via auto-shutdown',
  `auth_type`             VARCHAR(16)  NOT NULL DEFAULT 'PASSWORD' COMMENT 'KEYPAIR|PASSWORD',
  `keypair_id`            BIGINT       DEFAULT NULL COMMENT 'Bound SSH keypair id',
  `keypair_name`          VARCHAR(64)  DEFAULT NULL COMMENT 'Bound SSH keypair name',
  `security_group_id`     BIGINT       DEFAULT NULL COMMENT 'Bound security group id',
  `deletion_protection`   TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '1=protected against delete, 0=normal',
  `user_data`             TEXT         DEFAULT NULL COMMENT 'Cloud-init user-data script',
  `user_data_template`    VARCHAR(64)  DEFAULT NULL COMMENT 'Built-in cloud-init template id',
  `tags_json`             VARCHAR(1000) DEFAULT NULL COMMENT 'JSON resource tags',
  `remark`                VARCHAR(255) DEFAULT NULL COMMENT 'Notes',
  `created_at`            DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`            DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ecs_cloud_id` (`cloud_instance_id`),
  KEY `idx_ecs_user_id` (`user_id`),
  KEY `idx_ecs_status` (`status`),
  KEY `idx_ecs_auto_shutdown` (`auto_shutdown_enabled`, `auto_shutdown_at`),
  KEY `idx_ecs_lease_expire` (`lease_expire_at`),
  KEY `idx_ecs_keypair` (`keypair_id`),
  KEY `idx_ecs_sg` (`security_group_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='ECS instances';

CREATE TABLE IF NOT EXISTS `cloud_keypair` (
  `id`                 BIGINT       NOT NULL AUTO_INCREMENT COMMENT 'Primary key',
  `user_id`            BIGINT       NOT NULL COMMENT 'Owner user id',
  `name`               VARCHAR(64)  NOT NULL COMMENT 'Keypair name',
  `cloud_keypair_name` VARCHAR(128) NOT NULL COMMENT 'Huawei Cloud keypair name',
  `algorithm`          VARCHAR(16)  NOT NULL DEFAULT 'RSA' COMMENT 'RSA|ED25519|ECDSA',
  `public_key`         TEXT         NOT NULL COMMENT 'OpenSSH public key',
  `fingerprint`        VARCHAR(128) NOT NULL COMMENT 'OpenSSH SHA256 fingerprint',
  `created_at`         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_keypair_user_name` (`user_id`, `name`),
  KEY `idx_keypair_user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='SSH keypairs';

CREATE TABLE IF NOT EXISTS `cloud_async_task` (
  `id`             BIGINT       NOT NULL AUTO_INCREMENT COMMENT 'Primary key',
  `task_no`        VARCHAR(64)  NOT NULL COMMENT 'Unique task number',
  `user_id`        BIGINT       NOT NULL COMMENT 'Owner user id',
  `resource_type`  VARCHAR(32)  NOT NULL COMMENT 'ECS|EVS|EIP',
  `resource_id`    BIGINT       DEFAULT NULL COMMENT 'Local resource record id',
  `action`         VARCHAR(32)  NOT NULL COMMENT 'CREATE|START|STOP|REBOOT|DELETE',
  `cloud_job_id`   VARCHAR(128) DEFAULT NULL COMMENT 'Huawei Cloud async job id',
  `status`         VARCHAR(32)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING|RUNNING|SUCCESS|FAILED',
  `progress`       INT          NOT NULL DEFAULT 0 COMMENT '0-100',
  `result_message` VARCHAR(512) DEFAULT NULL COMMENT 'Execution result or error',
  `created_at`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_async_task_no` (`task_no`),
  KEY `idx_async_user_status` (`user_id`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Async cloud operation tasks';

-- ============================================================
-- 3. Storage Tables (EVS & OBS)
-- ============================================================

CREATE TABLE IF NOT EXISTS `cloud_evs_volume` (
  `id`                BIGINT       NOT NULL AUTO_INCREMENT COMMENT 'Primary key',
  `user_id`           BIGINT       NOT NULL COMMENT 'Owner user id',
  `cloud_volume_id`   VARCHAR(64)  NOT NULL COMMENT 'Huawei Cloud EVS id or mock id',
  `volume_name`       VARCHAR(128) NOT NULL COMMENT 'Disk name',
  `volume_type`       VARCHAR(32)  NOT NULL DEFAULT 'SAS' COMMENT 'SAS|SSD|GPSSD',
  `size_gb`           INT          NOT NULL COMMENT 'Capacity in GB',
  `availability_zone` VARCHAR(32)  NOT NULL DEFAULT 'cn-north-4a' COMMENT 'AZ',
  `status`            VARCHAR(32)  NOT NULL DEFAULT 'AVAILABLE' COMMENT 'CREATING|AVAILABLE|IN_USE|DELETING|ERROR',
  `attached_ecs_id`   BIGINT       DEFAULT NULL COMMENT 'Attached local ECS id',
  `device_name`       VARCHAR(32)  DEFAULT NULL COMMENT 'Mount device e.g. /dev/vdb',
  `created_at`        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_evs_cloud_id` (`cloud_volume_id`),
  KEY `idx_evs_user_id` (`user_id`),
  KEY `idx_evs_ecs_id` (`attached_ecs_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='EVS block volumes';

CREATE TABLE IF NOT EXISTS `cloud_obs_bucket` (
  `id`               BIGINT       NOT NULL AUTO_INCREMENT COMMENT 'Primary key',
  `user_id`          BIGINT       NOT NULL COMMENT 'Owner user id',
  `bucket_name`      VARCHAR(64)  NOT NULL COMMENT 'Globally unique bucket name',
  `region`           VARCHAR(32)  NOT NULL DEFAULT 'cn-north-4' COMMENT 'OBS region',
  `storage_class`    VARCHAR(32)  NOT NULL DEFAULT 'STANDARD' COMMENT 'STANDARD|WARM|COLD',
  `acl`              VARCHAR(32)  NOT NULL DEFAULT 'PRIVATE' COMMENT 'PRIVATE|PUBLIC_READ',
  `object_count`     INT          NOT NULL DEFAULT 0 COMMENT 'Cached object count',
  `total_size_bytes` BIGINT       NOT NULL DEFAULT 0 COMMENT 'Cached total bytes',
  `created_at`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_obs_bucket_name` (`bucket_name`),
  KEY `idx_obs_bucket_user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='OBS buckets';

CREATE TABLE IF NOT EXISTS `cloud_obs_object` (
  `id`           BIGINT       NOT NULL AUTO_INCREMENT COMMENT 'Primary key',
  `bucket_id`    BIGINT       NOT NULL COMMENT 'FK to cloud_obs_bucket.id',
  `user_id`      BIGINT       NOT NULL COMMENT 'Uploader user id',
  `object_key`   VARCHAR(255) NOT NULL COMMENT 'Object key path',
  `size_bytes`   BIGINT       NOT NULL DEFAULT 0 COMMENT 'File size in bytes',
  `content_type` VARCHAR(128) DEFAULT 'application/octet-stream' COMMENT 'MIME type',
  `etag`         VARCHAR(64)  DEFAULT NULL COMMENT 'Object ETag',
  `storage_path` VARCHAR(512) DEFAULT NULL COMMENT 'Local mock storage path if mock mode',
  `created_at`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_obs_bucket_key` (`bucket_id`, `object_key`),
  KEY `idx_obs_obj_user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='OBS objects';

-- ============================================================
-- 4. Network Tables (VPC, Subnet, Security Group, EIP)
-- ============================================================

CREATE TABLE IF NOT EXISTS `cloud_vpc` (
  `id`           BIGINT       NOT NULL AUTO_INCREMENT COMMENT 'Primary key',
  `user_id`      BIGINT       NOT NULL COMMENT 'Owner user id',
  `cloud_vpc_id` VARCHAR(64)  NOT NULL COMMENT 'Huawei Cloud VPC id or mock id',
  `vpc_name`     VARCHAR(128) NOT NULL COMMENT 'VPC name',
  `cidr_block`   VARCHAR(32)  NOT NULL DEFAULT '192.168.0.0/16' COMMENT 'CIDR block',
  `region`       VARCHAR(32)  NOT NULL DEFAULT 'cn-north-4' COMMENT 'Region',
  `status`       VARCHAR(32)  NOT NULL DEFAULT 'OK' COMMENT 'OK|CREATING|ERROR',
  `created_at`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_vpc_cloud_id` (`cloud_vpc_id`),
  KEY `idx_vpc_user_id` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Virtual Private Clouds';

CREATE TABLE IF NOT EXISTS `cloud_subnet` (
  `id`                BIGINT       NOT NULL AUTO_INCREMENT COMMENT 'Primary key',
  `user_id`           BIGINT       NOT NULL COMMENT 'Owner user id',
  `vpc_id`            BIGINT       NOT NULL COMMENT 'FK to cloud_vpc.id',
  `cloud_subnet_id`   VARCHAR(64)  NOT NULL COMMENT 'Huawei Cloud subnet id or mock id',
  `subnet_name`       VARCHAR(128) NOT NULL COMMENT 'Subnet name',
  `cidr_block`        VARCHAR(32)  NOT NULL COMMENT 'Subnet CIDR e.g. 192.168.1.0/24',
  `gateway_ip`        VARCHAR(64)  NOT NULL COMMENT 'Gateway IP',
  `availability_zone` VARCHAR(32)  NOT NULL DEFAULT 'cn-north-4a' COMMENT 'AZ',
  `status`            VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE|ERROR',
  `created_at`        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_subnet_cloud_id` (`cloud_subnet_id`),
  KEY `idx_subnet_vpc_id` (`vpc_id`),
  KEY `idx_subnet_user_id` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='VPC subnets';

CREATE TABLE IF NOT EXISTS `cloud_security_group` (
  `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT 'Primary key',
  `user_id`     BIGINT       NOT NULL COMMENT 'Owner user id',
  `cloud_sg_id` VARCHAR(64)  NOT NULL COMMENT 'Huawei Cloud SG id or mock id',
  `sg_name`     VARCHAR(128) NOT NULL COMMENT 'Security group name',
  `vpc_id`      BIGINT       DEFAULT NULL COMMENT 'Optional VPC id',
  `description` VARCHAR(255) DEFAULT NULL COMMENT 'Description',
  `created_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sg_cloud_id` (`cloud_sg_id`),
  KEY `idx_sg_user_id` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Security groups';

CREATE TABLE IF NOT EXISTS `cloud_security_group_rule` (
  `id`               BIGINT      NOT NULL AUTO_INCREMENT COMMENT 'Primary key',
  `sg_id`            BIGINT      NOT NULL COMMENT 'FK to cloud_security_group.id',
  `cloud_rule_id`    VARCHAR(64) NOT NULL COMMENT 'Huawei Cloud rule id or mock id',
  `direction`        VARCHAR(16) NOT NULL COMMENT 'ingress|egress',
  `ethertype`        VARCHAR(16) NOT NULL DEFAULT 'IPv4' COMMENT 'IPv4|IPv6',
  `protocol`         VARCHAR(16) NOT NULL DEFAULT 'tcp' COMMENT 'tcp|udp|icmp|any',
  `port_range`       VARCHAR(32) DEFAULT '1-65535' COMMENT 'e.g. 22, 80, 8080-8090',
  `remote_ip_prefix` VARCHAR(64) NOT NULL DEFAULT '0.0.0.0/0' COMMENT 'Remote CIDR',
  `action`           VARCHAR(16) NOT NULL DEFAULT 'allow' COMMENT 'allow|deny',
  `priority`         INT         NOT NULL DEFAULT 1 COMMENT 'Rule priority',
  `created_at`       DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sg_rule_cloud_id` (`cloud_rule_id`),
  KEY `idx_sg_rule_sg_id` (`sg_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Security group rules';

CREATE TABLE IF NOT EXISTS `cloud_eip` (
  `id`             BIGINT      NOT NULL AUTO_INCREMENT COMMENT 'Primary key',
  `user_id`        BIGINT      NOT NULL COMMENT 'Owner user id',
  `cloud_eip_id`   VARCHAR(64) NOT NULL COMMENT 'Huawei Cloud EIP id or mock id',
  `public_ip`      VARCHAR(64) NOT NULL COMMENT 'Public IPv4 address',
  `bandwidth_mbps` INT         NOT NULL DEFAULT 5 COMMENT 'Bandwidth in Mbps',
  `charge_mode`    VARCHAR(32) NOT NULL DEFAULT 'traffic' COMMENT 'traffic|bandwidth',
  `status`         VARCHAR(32) NOT NULL DEFAULT 'DOWN' COMMENT 'ACTIVE|DOWN|ERROR',
  `bound_ecs_id`   BIGINT      DEFAULT NULL COMMENT 'Bound local ECS id',
  `created_at`     DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`     DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_eip_cloud_id` (`cloud_eip_id`),
  KEY `idx_eip_user_id` (`user_id`),
  KEY `idx_eip_ecs_id` (`bound_ecs_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Elastic IP addresses';

-- ============================================================
-- 5. Monitoring & In-App Alert Tables (CES)
-- ============================================================

CREATE TABLE IF NOT EXISTS `monitor_alert_rule` (
  `id`                  BIGINT         NOT NULL AUTO_INCREMENT COMMENT 'Primary key',
  `user_id`             BIGINT         NOT NULL COMMENT 'Owner user id',
  `rule_name`           VARCHAR(128)   NOT NULL COMMENT 'Alert rule name',
  `ecs_id`              BIGINT         NOT NULL COMMENT 'Target local ECS id',
  `metric_name`         VARCHAR(64)    NOT NULL COMMENT 'cpu_util|disk_read_bytes_rate|disk_write_bytes_rate|network_incoming_bytes_rate|network_outgoing_bytes_rate',
  `comparison_operator` VARCHAR(8)     NOT NULL DEFAULT '>' COMMENT '>|>=|<|<=',
  `threshold_value`     DECIMAL(10, 2) NOT NULL COMMENT 'Threshold value',
  `period_seconds`      INT            NOT NULL DEFAULT 300 COMMENT 'Evaluation period in seconds',
  `alert_level`         VARCHAR(16)    NOT NULL DEFAULT 'WARNING' COMMENT 'INFO|WARNING|CRITICAL',
  `enabled`             TINYINT        NOT NULL DEFAULT 1 COMMENT '1=enabled, 0=disabled',
  `created_at`          DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`          DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_alert_rule_user` (`user_id`),
  KEY `idx_alert_rule_ecs` (`ecs_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='CES alert rules';

CREATE TABLE IF NOT EXISTS `monitor_alert_record` (
  `id`              BIGINT         NOT NULL AUTO_INCREMENT COMMENT 'Primary key',
  `rule_id`         BIGINT         NOT NULL COMMENT 'FK to monitor_alert_rule.id',
  `user_id`         BIGINT         NOT NULL COMMENT 'Target user id',
  `ecs_id`          BIGINT         NOT NULL COMMENT 'Target local ECS id',
  `metric_name`     VARCHAR(64)    NOT NULL COMMENT 'Metric name',
  `current_value`   DECIMAL(10, 2) NOT NULL COMMENT 'Observed metric value',
  `threshold_value` DECIMAL(10, 2) NOT NULL COMMENT 'Rule threshold value',
  `alert_level`     VARCHAR(16)    NOT NULL DEFAULT 'WARNING' COMMENT 'INFO|WARNING|CRITICAL',
  `message`         VARCHAR(512)   NOT NULL COMMENT 'Alert description',
  `is_read`         TINYINT        NOT NULL DEFAULT 0 COMMENT '0=unread, 1=read',
  `handle_status`   VARCHAR(24)    NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN|ACKNOWLEDGED|RESOLVED',
  `handled_by`      VARCHAR(64)    DEFAULT NULL COMMENT 'Operator username',
  `handle_note`     VARCHAR(255)   DEFAULT NULL COMMENT 'Handling comment',
  `handled_at`      DATETIME       DEFAULT NULL COMMENT 'Handled timestamp',
  `triggered_at`    DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_alert_rec_user_read` (`user_id`, `is_read`),
  KEY `idx_alert_rec_triggered` (`triggered_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='In-app alert records';

-- ============================================================
-- 6. Seed Data
-- ============================================================

INSERT INTO `sys_role` (`id`, `role_code`, `role_name`, `description`) VALUES
  (1, 'ADMIN', '系统管理员', '拥有平台全部管理权限与全局资源配额调度能力'),
  (2, 'USER', '普通实训用户', '可在分配配额内管理个人云主机、存储、网络与监控告警')
ON DUPLICATE KEY UPDATE `role_name` = VALUES(`role_name`);

INSERT INTO `sys_permission` (`id`, `perm_code`, `perm_name`, `module`) VALUES
  (1, 'ecs:view', '查看云主机', 'ecs'),
  (2, 'ecs:manage', '创建与控制云主机', 'ecs'),
  (3, 'evs:manage', '管理云硬盘', 'evs'),
  (4, 'obs:manage', '管理对象存储', 'obs'),
  (5, 'network:manage', '管理VPC/安全组/EIP', 'network'),
  (6, 'monitor:manage', '查看监控与配置告警', 'monitor'),
  (7, 'sys:user:manage', '管理用户账号', 'admin'),
  (8, 'sys:quota:manage', '管理用户配额', 'admin'),
  (9, 'sys:audit:view', '查看全平台审计日志', 'admin')
ON DUPLICATE KEY UPDATE `perm_code` = VALUES(`perm_code`), `perm_name` = VALUES(`perm_name`);

INSERT INTO `sys_role_permission` (`role_id`, `permission_id`) VALUES
  (1, 1), (1, 2), (1, 3), (1, 4), (1, 5), (1, 6), (1, 7), (1, 8), (1, 9),
  (2, 1), (2, 2), (2, 3), (2, 4), (2, 5), (2, 6)
ON DUPLICATE KEY UPDATE `role_id` = VALUES(`role_id`);

-- Verified BCrypt hashes: admin -> Admin@123456, student01 -> Student@123456
INSERT INTO `sys_user` (`id`, `username`, `password_hash`, `nickname`, `email`, `role_id`, `status`) VALUES
  (1, 'admin', '$2a$10$46X5cmKKdzA3qTXHTQrc1uAMsOavsU7rRM.FAh9j1zJoXpUHGjBtO', '平台管理员', 'admin@iaas.local', 1, 1),
  (2, 'student01', '$2a$10$Vytds2IqV3KMqRthlJpf5u3vnTrpbLLBuvYCCj245dX4jjAmAfjuK', '实训学生01', 'student01@iaas.local', 2, 1)
ON DUPLICATE KEY UPDATE `password_hash` = VALUES(`password_hash`), `nickname` = VALUES(`nickname`);

INSERT INTO `user_quota` (`user_id`, `max_ecs_count`, `max_vcpu`, `max_memory_gb`, `max_evs_count`, `max_evs_gb`, `max_obs_buckets`, `max_eip_count`, `default_auto_shutdown_hour`) VALUES
  (1, 20, 64, 128, 30, 2000, 10, 10, 0),
  (2, 3, 8, 16, 5, 200, 3, 2, 2)
ON DUPLICATE KEY UPDATE `max_ecs_count` = VALUES(`max_ecs_count`);

CREATE TABLE IF NOT EXISTS `cloud_api_log` (
  `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT 'Primary key',
  `service_name`    VARCHAR(32)  NOT NULL COMMENT 'IAM|ECS|EVS|OBS|VPC|EIP|CES|IMS|BSS',
  `operation`       VARCHAR(64)  NOT NULL COMMENT 'Adapter/SDK operation name',
  `region`          VARCHAR(32)  DEFAULT NULL COMMENT 'Target region',
  `cloud_mode`      VARCHAR(16)  NOT NULL COMMENT 'mock|huaweicloud',
  `success`         TINYINT(1)   NOT NULL COMMENT '1=success, 0=failed',
  `http_status`     INT          DEFAULT NULL COMMENT 'HTTP status code',
  `error_code`      VARCHAR(64)  DEFAULT NULL COMMENT 'Cloud error code',
  `error_category`  VARCHAR(32)  DEFAULT NULL COMMENT 'Translated diagnostic category',
  `error_message`   VARCHAR(512) DEFAULT NULL COMMENT 'Sanitized short error message',
  `request_id`      VARCHAR(64)  DEFAULT NULL COMMENT 'Huawei Cloud X-Request-Id',
  `retry_count`     INT          NOT NULL DEFAULT 0 COMMENT 'Retry attempts executed',
  `latency_ms`      BIGINT       NOT NULL DEFAULT 0 COMMENT 'Total call latency in ms',
  `triggered_by`    VARCHAR(64)  DEFAULT NULL COMMENT 'Username or SCHEDULER/SYSTEM',
  `created_at`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_cloud_api_log_created` (`created_at`),
  KEY `idx_cloud_api_log_service_status` (`service_name`, `success`),
  KEY `idx_cloud_api_log_req_id` (`request_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Unified Huawei Cloud API call & error log';

CREATE TABLE IF NOT EXISTS `cloud_evs_snapshot` (
  `id`                BIGINT       NOT NULL AUTO_INCREMENT COMMENT 'Primary key',
  `user_id`           BIGINT       NOT NULL COMMENT 'Owner user id',
  `volume_id`         BIGINT       NOT NULL COMMENT 'Local cloud_evs_volume.id',
  `cloud_snapshot_id` VARCHAR(128) NOT NULL COMMENT 'Huawei Cloud snapshot id or mock id',
  `name`              VARCHAR(128) NOT NULL COMMENT 'Snapshot display name',
  `description`       VARCHAR(255) DEFAULT NULL COMMENT 'Optional snapshot description',
  `size_gb`           INT          NOT NULL COMMENT 'Snapshot capacity in GiB',
  `status`            VARCHAR(32)  NOT NULL DEFAULT 'AVAILABLE' COMMENT 'CREATING|AVAILABLE|ROLLING_BACK|ERROR',
  `created_at`        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_evs_snapshot_cloud_id` (`cloud_snapshot_id`),
  KEY `idx_evs_snapshot_user` (`user_id`),
  KEY `idx_evs_snapshot_volume` (`volume_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='EVS volume snapshots';

CREATE TABLE IF NOT EXISTS `cloud_private_image` (
  `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT 'Primary key',
  `user_id`         BIGINT       NOT NULL COMMENT 'Owner user id',
  `source_ecs_id`   BIGINT       DEFAULT NULL COMMENT 'Source local ECS id',
  `source_ecs_name` VARCHAR(128) DEFAULT NULL COMMENT 'Source ECS display name',
  `cloud_image_id`  VARCHAR(128) NOT NULL COMMENT 'Huawei Cloud IMS image id or mock id',
  `name`            VARCHAR(128) NOT NULL COMMENT 'Private image name',
  `description`     VARCHAR(255) DEFAULT NULL COMMENT 'Optional image description',
  `os_type`         VARCHAR(64)  NOT NULL DEFAULT 'Linux' COMMENT 'OS type (Linux|Windows|Other)',
  `min_disk_gb`     INT          NOT NULL DEFAULT 40 COMMENT 'Minimum system disk size in GiB',
  `size_mb`         BIGINT       DEFAULT NULL COMMENT 'Image size in MiB',
  `status`          VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE' COMMENT 'CREATING|SAVING|ACTIVE|ERROR',
  `created_at`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_private_image_cloud_id` (`cloud_image_id`),
  KEY `idx_private_image_user` (`user_id`),
  KEY `idx_private_image_source_ecs` (`source_ecs_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='IMS private images created from ECS instances';

CREATE TABLE IF NOT EXISTS `cloud_snapshot_policy` (
  `id`               BIGINT       NOT NULL AUTO_INCREMENT COMMENT 'Primary key',
  `user_id`          BIGINT       NOT NULL COMMENT 'Owner user id',
  `volume_id`        BIGINT       NOT NULL COMMENT 'Target local cloud_evs_volume.id',
  `policy_name`      VARCHAR(128) NOT NULL COMMENT 'Snapshot policy display name',
  `frequency`        VARCHAR(16)  NOT NULL DEFAULT 'DAILY' COMMENT 'DAILY|WEEKLY',
  `day_of_week`      INT          DEFAULT NULL COMMENT '1-7 for WEEKLY',
  `run_hour`         INT          NOT NULL DEFAULT 2 COMMENT '0-23 UTC/local execution hour',
  `max_retain_count` INT          NOT NULL DEFAULT 7 COMMENT 'Maximum retained snapshots per volume',
  `enabled`          TINYINT(1)   NOT NULL DEFAULT 1 COMMENT '1=enabled, 0=disabled',
  `last_run_at`      DATETIME     DEFAULT NULL COMMENT 'Last execution timestamp',
  `last_run_status`  VARCHAR(32)  DEFAULT NULL COMMENT 'SUCCESS|FAILED',
  `last_run_message` VARCHAR(255) DEFAULT NULL COMMENT 'Last execution summary message',
  `created_at`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_snapshot_policy_volume` (`volume_id`),
  KEY `idx_snapshot_policy_user` (`user_id`),
  KEY `idx_snapshot_policy_enabled` (`enabled`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Automated EVS snapshot retention policies';

SET FOREIGN_KEY_CHECKS = 1;
