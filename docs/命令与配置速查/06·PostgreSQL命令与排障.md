# 06 · PostgreSQL 命令与排障速查

> **定位**：`psql` 命令行交互元命令（`\l` / `\dt` / `\d` / `\x`）、`pg_dump` 备份恢复，以及慢查询、锁表、连接数排查 SQL 速查；全部适配本项目 `research-postgres` 容器。
> **返回总览**：[00 · 命令与配置速查总索引](./00·总索引.md) ｜ **关联课程**：[SQL基础实战](../SQL基础实战/00·课程总纲.md) / [数据库建表双轨与Flyway欠账复盘](../服务架构/数据库建表双轨与Flyway欠账复盘.md)

---

## 目录

- [一、连接 PostgreSQL（本项目容器直连）](#pg-1)
- [二、psql 高频元命令（反斜杠命令，MySQL 转 PG 必背）](#pg-2)
- [三、备份、导出与恢复（pg_dump / psql）](#pg-3)
- [四、线上/本地排障常用系统 SQL（连接数 / 慢查询 / 锁表 / 表大小）](#pg-4)
- [五、MySQL vs PostgreSQL 常用命令对照](#pg-5)

---

<a id="pg-1"></a>
## 一、连接 PostgreSQL（本项目容器直连）

本项目 `backend/docker/docker-compose.yml` 中的默认凭据：
- 容器名：`research-postgres`
- 数据库：`research_agent`
- 用户名 / 密码：`postgres` / `postgres`

```bash
# 1. 进入交互式 psql 终端
docker exec -it research-postgres psql -U postgres -d research_agent

# 2. 不进交互终端，直接执行单条 SQL（脚本/排障最爽）
docker exec research-postgres psql -U postgres -d research_agent -c "SELECT * FROM l1_tags LIMIT 10;"

# 3. 执行本地一份 .sql 文件（如手动跑迁移或初始化数据）
Get-Content .\init.sql | docker exec -i research-postgres psql -U postgres -d research_agent

# 4. 检查数据库是否就绪（健康探针同款命令）
docker exec research-postgres pg_isready -U postgres -d research_agent
```

> **可视化替代**：运行 `.\start-dev-docker.ps1` 后可直接打开 **Adminer**（`http://localhost:8081`，系统选 PostgreSQL、服务器 `postgres`、用户/密码 `postgres`、库 `research_agent`），或使用 DataGrip / Navicat / DBeaver。

---

<a id="pg-2"></a>
## 二、psql 高频元命令（反斜杠命令，MySQL 转 PG 必背）

> 在 `psql` 终端里，普通 SQL 必须以分号 `;` 结尾；**反斜杠元命令（如 `\dt`）不需要分号，回车即执行**。

```sql
\l                 -- 列出所有数据库（等价 MySQL 的 SHOW DATABASES）
\c research_agent  -- 切换数据库（等价 MySQL 的 USE research_agent）
\dt                -- 列出当前库 public schema 下的所有表（等价 SHOW TABLES）
\dt+               -- 带表大小与备注列出所有表
\d l1_tags         -- 查看表结构：字段、类型、默认值、主键、索引（等价 DESC + SHOW INDEX）
\d+ l1_tags        -- 更详细的表结构（含字段注释、存储方式）
\di                -- 列出当前库所有索引
\du                -- 列出所有用户/角色与权限
\dn                -- 列出所有 Schema（命名空间，默认是 public）

\x                 -- 开启/关闭"列式展开显示"（字段很多时必开，等价 MySQL 的 \G）
\timing            -- 开启/关闭每条 SQL 的执行耗时统计（调优必开）
\e                 -- 打开编辑器写长 SQL
\q                 -- 退出 psql（Ctrl+D 也可）
\?                 -- 查看所有反斜杠元命令帮助
```

---

<a id="pg-3"></a>
## 三、备份、导出与恢复（pg_dump / psql）

```bash
# 1. 导出整个数据库为纯文本 SQL（最通用，适合小中型库与版本对比）
docker exec research-postgres pg_dump -U postgres -d research_agent > backup.sql

# 2. 只导出某张表（如 l1_tags）
docker exec research-postgres pg_dump -U postgres -d research_agent -t l1_tags > l1_tags.sql

# 3. 只导表结构不导数据（-s = schema-only）
docker exec research-postgres pg_dump -U postgres -d research_agent -s > schema.sql

# 4. 导出自定义压缩格式（-Fc，大库推荐，支持并发恢复）
docker exec research-postgres pg_dump -U postgres -d research_agent -Fc > backup.dump

# 5. 从 .sql 文件恢复
Get-Content .\backup.sql | docker exec -i research-postgres psql -U postgres -d research_agent
```

---

<a id="pg-4"></a>
## 四、线上/本地排障常用系统 SQL（连接数 / 慢查询 / 锁表 / 表大小）

```sql
-- 1. 查看 Flyway 迁移历史（排查表没建出来、校验和失败）
SELECT installed_rank, version, description, success, installed_on
FROM flyway_schema_history
ORDER BY installed_rank DESC;

-- 2. 查看当前活跃连接与正在执行的 SQL（排查连接池打满、慢查询）
SELECT pid, usename, state, now() - query_start AS duration, left(query, 120) AS sql
FROM pg_stat_activity
WHERE datname = 'research_agent'
ORDER BY duration DESC;

-- 3. 查看谁阻塞了谁（锁表 / 死锁排查神器）
SELECT
  blocked.pid AS blocked_pid,
  blocked.query AS blocked_sql,
  blocking.pid AS blocking_pid,
  blocking.query AS blocking_sql
FROM pg_stat_activity blocked
JOIN pg_locks bl ON bl.pid = blocked.pid AND NOT bl.granted
JOIN pg_locks kl ON kl.locktype = bl.locktype
  AND kl.database IS NOT DISTINCT FROM bl.database
  AND kl.relation IS NOT DISTINCT FROM bl.relation
  AND kl.page IS NOT DISTINCT FROM bl.page
  AND kl.tuple IS NOT DISTINCT FROM bl.tuple
  AND kl.transactionid IS NOT DISTINCT FROM bl.transactionid
  AND kl.pid != bl.pid
JOIN pg_stat_activity blocking ON blocking.pid = kl.pid;

-- 4. 优雅取消某条慢查询 / 强制断开某个卡死会话
SELECT pg_cancel_backend(<pid>);      -- 温和：只取消当前查询，不断连接
SELECT pg_terminate_backend(<pid>);   -- 强制：直接踢掉连接（回滚其未提交事务）

-- 5. 查看执行计划与真实耗时（SQL 性能调优必用）
EXPLAIN (ANALYZE, BUFFERS)
SELECT * FROM l1_tags WHERE name = 'java';
--   注意：EXPLAIN ANALYZE 会真实执行 SQL！写操作（UPDATE/DELETE）请包在 BEGIN; ... ROLLBACK; 里测

-- 6. 查看各表占用磁盘大小（Top 10）
SELECT relname AS table_name,
       pg_size_pretty(pg_total_relation_size(relid)) AS total_size
FROM pg_catalog.pg_statio_user_tables
ORDER BY pg_total_relation_size(relid) DESC
LIMIT 10;
```

---

<a id="pg-5"></a>
## 五、MySQL vs PostgreSQL 常用命令对照

| 需求 | MySQL | PostgreSQL (`psql`) |
|---|---|---|
| 列出所有库 | `SHOW DATABASES;` | `\l` |
| 切换库 | `USE db;` | `\c db` |
| 列出所有表 | `SHOW TABLES;` | `\dt` |
| 看表结构 | `DESC tbl;` / `SHOW CREATE TABLE tbl;` | `\d tbl` / `\d+ tbl` |
| 竖排展示宽表 | `SELECT ... \G` | `\x`（开关）后执行 SQL |
| 查看当前会话 | `SHOW PROCESSLIST;` | `SELECT * FROM pg_stat_activity;` |
| 杀掉会话 | `KILL <id>;` | `SELECT pg_terminate_backend(<pid>);` |
| 逻辑备份 | `mysqldump` | `pg_dump` |
