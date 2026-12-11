-- ============================================================
-- V6：L4 幂等与并发（l1_tag 乐观锁 version + 幂等记录表 idempotency_record）
--
-- 与 schema-dev.sql 保持完全同步（H2 dev 与 PostgreSQL Flyway 双通道一致）。
-- ============================================================

-- ① l1_tag 新增乐观锁版本列（默认值 0）
ALTER TABLE l1_tag ADD COLUMN IF NOT EXISTS version INT NOT NULL DEFAULT 0;

-- ② 新增幂等记录表（Idempotency-Key）
CREATE TABLE IF NOT EXISTS idempotency_record (
    idem_key            VARCHAR(128) PRIMARY KEY,
    request_fingerprint VARCHAR(64)  NOT NULL,
    status              VARCHAR(32)  NOT NULL,
    response_status     INT          NULL,
    response_body       TEXT         NULL,
    create_time         TIMESTAMP WITH TIME ZONE NOT NULL,
    expire_time         TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_idempotency_record_expire_time ON idempotency_record (expire_time);
