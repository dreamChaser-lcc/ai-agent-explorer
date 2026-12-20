-- ============================================================
-- V7：L6 标签事件消费幂等去重与死信记录表（tag_event_consumed）
--
-- 与 schema-dev.sql 保持完全同步（H2 dev 与 PostgreSQL Flyway 双通道一致）。
-- ============================================================
CREATE TABLE IF NOT EXISTS tag_event_consumed (
    event_id      VARCHAR(64)  PRIMARY KEY,
    event_type    VARCHAR(32)  NOT NULL,
    tag_id        UUID         NULL,
    consumed_at   TIMESTAMP WITH TIME ZONE NOT NULL,
    status        VARCHAR(32)  NOT NULL,
    error_message VARCHAR(512) NULL
);

CREATE INDEX IF NOT EXISTS idx_tag_event_consumed_tag_id ON tag_event_consumed (tag_id);
CREATE INDEX IF NOT EXISTS idx_tag_event_consumed_status ON tag_event_consumed (status);
