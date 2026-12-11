# 云服务器 MySQL 8 + Redis 生产模式接入指南（`prod` Profile）

本系统采用双模式设计：
- `dev`（默认）：本地 H2 + Caffeine，零依赖即开即用；
- `prod`：接入你自己的云服务器 **MySQL 8 + Redis**（自动启用 Redis 热点问答缓存 + Redis List 多轮会话记忆 + Redis ZSET Lua 原子滑动窗口限流）。

---

## 第一步：在云服务器创建 MySQL 数据库

登录云服务器的 MySQL，执行：

```sql
CREATE DATABASE IF NOT EXISTS course_ai_agent
  DEFAULT CHARACTER SET utf8mb4
  COLLATE utf8mb4_unicode_ci;
```

> 启动应用时 `spring.sql.init.mode=always` 会自动执行 `schema.sql` 建好全部 4 张表，无需手动建表。

---

## 第二步：在云服务器安装并启动 Redis（Linux 一条命令）

- **Ubuntu / Debian**：
  ```bash
  sudo apt update && sudo apt install -y redis-server
  ```
- **CentOS / Rocky / Alibaba Cloud Linux**：
  ```bash
  sudo yum install -y redis
  ```

### 开启远程安全访问（务必设置强密码！）
编辑 `/etc/redis/redis.conf`（或 `/etc/redis.conf`）：
1. 注释掉 `bind 127.0.0.1`（或改为 `bind 0.0.0.0`）；
2. 设置密码：`requirepass 你的强密码`；
3. 重启 Redis：`sudo systemctl restart redis-server`（或 `redis`）；
4. 在云服务器控制台**安全组**中仅对你当前本机公网 IP 放行 `6379`（以及 MySQL `3306`）端口。

---

## 第三步：在 IDEA 中一键切换 `prod` 模式启动

在 IntelliJ IDEA -> `Run -> Edit Configurations -> CourseAiAgentApplication` 的 **Environment variables** 中填入：

```text
SPRING_PROFILES_ACTIVE=prod;DEEPSEEK_API_KEY=你的DeepSeekKey;DB_URL=jdbc:mysql://你的云服务器IP:3306/course_ai_agent?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&tcpKeepAlive=true&rewriteBatchedStatements=true&connectTimeout=10000&socketTimeout=60000;DB_USER=root;DB_PASSWORD=你的数据库密码;REDIS_HOST=你的云服务器IP;REDIS_PORT=6379;REDIS_PASSWORD=你的Redis密码
```

> **2GB 内存云服务器特别提醒**：同时跑 MySQL 8 + Redis 时内存较紧张，建议在云服务器检查 `free -h` 并确认 MySQL 的 `/etc/mysql/my.cnf` 中 `innodb_buffer_pool_size` 设为 `256M` 左右（以及给系统配 2GB Swap），防止 MySQL 高负载时被系统 OOM Killer 重启。

重启应用后打开 `http://localhost:8080/`：
- 右上角徽章变为 **`⚡ Redis 生产模式`**；
- 点击 **“刷新 PDF 索引”** 将 24 份课件写入云端 MySQL；
- 连续问两次同一个问题，第二次即触发 **Redis `Cache HIT · 0 Token`**！
