-- ============================================================
-- V5：补齐 L1/L3 标签域的 Flyway 历史欠账（l1_tag + task_tag）
--
-- 背景：
--   ① L1 标签域最小 CRUD（提交 4ea37f2）与 L3 查询增强（提交 d9f5934）
--      只把建表语句追加到了 schema-dev.sql（H2 dev 建表通道），
--      db/migration 下没有对应迁移；
--   ② dev（H2）每次启动都重跑 schema-dev.sql，所以本地一直"有表"，
--      Docker PostgreSQL 的表结构停在 V4 → 标签接口报
--      relation "l1_tag" does not exist；
--   ③ 与 V3/V4 同源欠账，这是第三次出现（前两次：audit_log、
--      version/idempotency_key），纪律：改表结构必须两边同步。
--
-- 兼容性：全部 IF NOT EXISTS——已手工建过表的库重复执行不报错，
--        与 schema-dev.sql 的幂等理念一致。
-- 对齐：表结构、列类型、索引名与 schema-dev.sql 完全一致，
--      避免 EXPLAIN 验证（L3ExplainController）在两种库上出现偏差。
-- ============================================================

-- ============================================================
-- L1 标签域最小 CRUD
-- ============================================================
CREATE TABLE IF NOT EXISTS l1_tag (
    id UUID PRIMARY KEY,
    name VARCHAR(255) NOT NULL,
    description TEXT NULL,
    status VARCHAR(32) NOT NULL,
    create_time TIMESTAMP WITH TIME ZONE NOT NULL,
    update_time TIMESTAMP WITH TIME ZONE NULL
);

-- 标签名业务唯一：重名 409 由数据库兜底（并发下也只有一个能插入成功）
CREATE UNIQUE INDEX IF NOT EXISTS idx_l1_tag_name ON l1_tag (name);

-- 状态筛选索引（列表接口 WHERE status = ?）
-- ★ 名字沿用 schema-dev.sql 的历史命名 uk_l1_tag_name——它索引的其实是 status，
--   不是唯一索引；改名会让 H2/PG 两边的 EXPLAIN 对照失去可比性，故保持原样。
CREATE INDEX IF NOT EXISTS uk_l1_tag_name ON l1_tag (status);

-- ============================================================
-- L3 任务-标签关联表（多对多）
-- ============================================================
CREATE TABLE IF NOT EXISTS task_tag (
    task_id     UUID NOT NULL,
    tag_id      UUID NOT NULL,
    create_time TIMESTAMP WITH TIME ZONE NOT NULL,
    -- 复合主键 = 天然唯一：同一任务同一标签只能打一次（L4 幂等会用到）
    PRIMARY KEY (task_id, tag_id)
);

-- 查"标签下的任务"走这个索引（tag_id 为条件）；
-- 反方向按 task_id 查询由复合主键的最左前缀天然覆盖，无需额外索引。
CREATE INDEX IF NOT EXISTS idx_task_tag_tag_id ON task_tag (tag_id);
