-- ============================================================
-- V9：A4 分布式事务 —— Transactional Outbox 本地消息表（outbox_event）
--
-- 设计目标：
--   1. 与业务表（如 l1_tag）在同一个本地数据库事务内原子写入（BEFORE_COMMIT），
--      彻底解决 L6 纯内存 AFTER_COMMIT 在进程崩溃/MQ 闪断时丢消息的残余漏洞；
--   2. 事务提交后快路径即时投递 + 定时任务按指数退避补偿重投，超限进入 DEAD 告警；
--   3. 与 schema-dev.sql 保持完全同步（PostgreSQL Flyway 与 H2 双通道一致）。
-- ============================================================
CREATE TABLE IF NOT EXISTS outbox_event (
    id             UUID PRIMARY KEY,
    event_id       VARCHAR(64)  NOT NULL,
    aggregate_type VARCHAR(64)  NOT NULL,
    aggregate_id   VARCHAR(64)  NULL,
    event_type     VARCHAR(64)  NOT NULL,
    topic          VARCHAR(128) NOT NULL,
    payload        TEXT         NOT NULL,
    status         VARCHAR(16)  NOT NULL,
    retry_count    INT          NOT NULL DEFAULT 0,
    max_retries    INT          NOT NULL DEFAULT 5,
    next_retry_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    last_error     VARCHAR(512) NULL,
    created_at     TIMESTAMP WITH TIME ZONE NOT NULL,
    sent_at        TIMESTAMP WITH TIME ZONE NULL,
    updated_at     TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_outbox_event_event_id ON outbox_event (event_id);
CREATE INDEX IF NOT EXISTS idx_outbox_event_status_next_retry ON outbox_event (status, next_retry_at);
CREATE INDEX IF NOT EXISTS idx_outbox_event_created_at ON outbox_event (created_at);
