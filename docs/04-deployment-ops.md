# 部署运维与故障排查手册

## 1. 环境前置条件

| 组件 | 推荐版本 | 说明 |
| --- | --- | --- |
| JDK | 17 LTS (Temurin / Oracle / OpenJDK) | 后端基于 Spring Boot 3.3.5 + Java 17 |
| Node.js & pnpm | Node.js 20+ / pnpm 9+ | 前端构建（`vue-tsc --noEmit && vite build`） |
| Docker & Compose | Docker Desktop / Compose v2 | 一键编排 MySQL 8.0 与 Redis 7 |
| Nginx（生产可选） | 1.24+ | 静态资源托管与 `/api/` 反向代理 |

### Windows PowerShell 7 常用环境初始化

若新开终端未预设 `JAVA_HOME`，可通过以下命令从当前 `java.exe` 自动推导：

```powershell
if (-not $env:JAVA_HOME) {
  $env:JAVA_HOME = Split-Path (Split-Path (Get-Command java).Source -Parent) -Parent
}
java -version
node -v
pnpm -v
```

> **Linux / macOS**：可通过 `export JAVA_HOME=$(dirname $(dirname $(readlink -f $(which java))))` 设置。

---

## 2. 本地开发环境启动流程

### 2.1 初始化环境变量

```powershell
Copy-Item .env.example .env
```

关键配置项（详见 `.env.example` 与 `backend/src/main/resources/application.yml`，后端与 Docker Compose 共同读取根目录 `.env`）：

- `CLOUD_MODE`：默认 `mock`；切换真实华为云时设为 `huaweicloud`（此时 `OBS_PRESIGN_SECRET`、`JWT_SECRET`、`MYSQL_PASSWORD` 不可为公开默认值或占位值，否则拒绝启动）。
- `JWT_SECRET`：生产环境务必替换为至少 32 字符的随机高强度密钥。
- `OBS_PRESIGN_SECRET`：OBS 预签名独立密钥，严禁与 `JWT_SECRET` 相同；`mock` 模式留空时每次启动随机生成临时密钥。
- `SWAGGER_ENABLED`：默认 `false`；仅当 `CLOUD_MODE=mock` 且 `SWAGGER_ENABLED=true` 时开放 `/swagger-ui.html` 与 `/v3/api-docs`。
- `CLOUD_MOCK_ASYNC_DELAY_MS`：Mock 模式 ECS 异步创建/删除模拟延迟（默认 `1500` ms）。
- `CLOUD_MOCK_OBS_STORAGE_DIR`：Mock OBS 本地文件根目录（默认 `./uploads/mock-obs`）。

### 2.2 启动 MySQL 8.0 与 Redis 7

```powershell
docker compose --env-file .env -f docker/docker-compose.yml up -d
```

首次启动会自动挂载 `sql/schema.sql` 至 `/docker-entrypoint-initdb.d/01-schema.sql`，完成 24 张业务/系统表建表及角色、权限、演示账号 (`admin` / `student01`)、初始配额写入。

### 2.3 启动后端与前端

```powershell
# 终端 1：后端（默认端口 8080）
cd backend
.\mvnw.cmd test
.\mvnw.cmd spring-boot:run

# 终端 2：前端（默认端口 5173，Vite 自动代理 /api -> localhost:8080）
cd frontend
pnpm install
pnpm run dev
```

访问地址：
- 前端控制台：`http://localhost:5173`
- 后端健康检查：`http://localhost:8080/api/v1/health`
- Swagger / OpenAPI 文档（默认关闭，需在 `CLOUD_MODE=mock` 下设置 `SWAGGER_ENABLED=true` 开启）：`http://localhost:8080/swagger-ui.html`

---

## 3. 生产环境构建与 Nginx 部署示例

### 3.1 打包产物

```powershell
# 1. 打包后端可执行 JAR
cd backend
.\mvnw.cmd clean package -DskipTests
# 产物：backend/target/iaas-platform-0.1.0-SNAPSHOT.jar

# 2. 打包前端静态资源
cd ..\frontend
pnpm run build
# 产物：frontend/dist/
```

### 3.2 启动后端服务（Linux / Windows 示例）

```bash
export SPRING_PROFILES_ACTIVE=prod
export MYSQL_HOST=127.0.0.1
export MYSQL_PASSWORD="<strong-mysql-password>"
export REDIS_HOST=127.0.0.1
export JWT_SECRET="<at-least-32-char-random-secret>"
export CLOUD_MODE=mock

java -Xms512m -Xmx1024m -jar iaas-platform-0.1.0-SNAPSHOT.jar --server.port=8080
```

### 3.3 Nginx 反向代理配置示例

注意需放开 `client_max_body_size` 以匹配后端 `50MB` OBS 对象上传限制，并配置 Vue History 路由回退：

```nginx
server {
    listen 80;
    server_name iaas.example.com;

    client_max_body_size 60m;

    root /var/www/huawei-iaas-frontend/dist;
    index index.html;

    location /api/ {
        proxy_pass http://127.0.0.1:8080/api/;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_read_timeout 60s;
    }

    location / {
        try_files $uri $uri/ /index.html;
    }
}
```

---

## 4. 数据库重置与 Redis Keyspace 说明

### 4.1 重置测试数据库（清空持久化卷并重建 Seed 数据）

```powershell
docker compose --env-file .env -f docker/docker-compose.yml down -v
docker compose --env-file .env -f docker/docker-compose.yml up -d
```

### 4.2 Redis Keyspace 一览

| Key 前缀 / 模式 | TTL | 存储内容 | 失效/清理策略 |
| --- | --- | --- | --- |
| `iaas:auth:token:<jti>` | 7200s (`jwt.expiration-seconds`) | `UserSession` JSON（含角色与权限列表） | 用户退出登录主动删除 / 到期自动过期 |
| `iaas:auth:user_tokens:<userId>` | 7200s (`jwt.expiration-seconds`) | 活跃会话 `jti` 集合（Set） | 登录刷新、登出移除；禁用/改角色/重置密码时批量吊销 |
| `iaas:auth:login_fail:*` / `iaas:auth:login_lock:*` | 300s / 30–300s（可配置） | 登录失败次数与临时锁定标记 | 登录成功立即清零；到达阈值触发 429 临时锁定 |
| `iaas:lock:quota:<userId>` | 15s | 用户级配额分布式锁 | EIP/ECS 配额校验与扣减完成后 Lua 原子释放 |
| `iaas:ecs:list:<scope>:<params>` | 60s (`iaas.cache.ecs-list-ttl-seconds`) | 分页 ECS 列表 JSON 缓存 | ECS 创建/启停/重启/删除/自动关机/EIP 绑定解绑时全量主动驱逐 |
| `iaas:task:<taskId>` | 3600s | 异步任务状态 `AsyncTaskVO` | 创建与异步终态回写覆盖 |
| `iaas:ces:metrics:<ecsId>:<range>` | 30s (`iaas.cache.ces-metrics-ttl-seconds`) | ECS 5 项监控指标时序数据 JSON | `forceRefresh=true` 绕过或 TTL 到期过期 |

---

## 5. 常见故障排查

| 现象 | 可能原因 | 排查与解决 |
| --- | --- | --- |
| `.\mvnw.cmd test` 提示 `JAVA_HOME not found` | PowerShell 会话未继承 `JAVA_HOME` | 执行 `$env:JAVA_HOME = Split-Path (Split-Path (Get-Command java).Source -Parent) -Parent` |
| 后端启动报错 `Communications link failure` | MySQL 容器尚未就绪或端口占用 | 检查 `docker ps`，确认 `3306` 健康后重启后端 |
| 前端登录后刷新页面 404 | 生产 Nginx 未配置 History 回退 | 确保配置了 `try_files $uri $uri/ /index.html;` |
| OBS 上传超过 1MB 被 Nginx 拦截 `413` | Nginx 默认 `client_max_body_size` 仅 1MB | 在 Nginx `server` 块中设置 `client_max_body_size 60m;` |
| 切换 `huaweicloud` 模式调用报 502 | AK/SK、ProjectId 或 Region 不匹配 | 核对 `.env` 变量并参考 [docs/05-huaweicloud-integration-guide.md](05-huaweicloud-integration-guide.md) |
