CREATE TABLE IF NOT EXISTS research_task (
    id UUID PRIMARY KEY,
    task_no VARCHAR(64) NOT NULL UNIQUE,
    title VARCHAR(255) NOT NULL,
    goal TEXT NOT NULL,
    execution_mode VARCHAR(32) NOT NULL,
    status VARCHAR(64) NOT NULL,
    current_stage VARCHAR(64) NOT NULL,
    current_step_id UUID NULL,
    requires_confirmation BOOLEAN NOT NULL DEFAULT FALSE,
    priority INTEGER NOT NULL DEFAULT 0,
    error_message TEXT NULL,
    created_by VARCHAR(128) NULL,
    started_at TIMESTAMP WITH TIME ZONE NULL,
    completed_at TIMESTAMP WITH TIME ZONE NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

-- 兼容已有库：老库（表已存在）缺 version 列时补上（IF NOT EXISTS → 本文件可重复执行）
ALTER TABLE research_task ADD COLUMN IF NOT EXISTS version BIGINT DEFAULT 0 NOT NULL;

-- 场景④：幂等键列（客户端带来的"请求唯一标记"——重复提交在数据库层被拦下）
ALTER TABLE research_task ADD COLUMN IF NOT EXISTS idempotency_key VARCHAR(128);

-- 场景③：列表查询索引（手写 SQL 的搭档——让"排序 + 分页 + 筛选"走索引）
-- idx_research_task_created_at：ORDER BY created_at DESC + LIMIT 直接走索引（免全表扫、免排序）
-- idx_research_task_status    ：WHERE status = ? 筛选走索引
CREATE INDEX IF NOT EXISTS idx_research_task_created_at ON research_task (created_at);
CREATE INDEX IF NOT EXISTS idx_research_task_status ON research_task (status);

-- 场景④：幂等键唯一索引（唯一约束 = 并发仲裁者）
-- ★ 多个 NULL 不冲突：不带幂等键的老请求互不影响；同键并发时数据库作最终仲裁
CREATE UNIQUE INDEX IF NOT EXISTS uq_research_task_idempotency_key ON research_task (idempotency_key);

CREATE TABLE IF NOT EXISTS research_plan (
    id UUID PRIMARY KEY,
    task_id UUID NOT NULL,
    version INTEGER NOT NULL,
    plan_summary TEXT NOT NULL,
    plan_objective TEXT NOT NULL,
    status VARCHAR(64) NOT NULL,
    confirmation_status VARCHAR(64) NOT NULL,
    planner_model VARCHAR(128) NULL,
    planner_prompt_snapshot TEXT NULL,
    raw_plan_payload JSON NULL,
    confirmed_at TIMESTAMP WITH TIME ZONE NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE IF NOT EXISTS research_step (
    id UUID PRIMARY KEY,
    task_id UUID NOT NULL,
    plan_id UUID NOT NULL,
    step_no INTEGER NOT NULL,
    step_type VARCHAR(64) NOT NULL,
    title VARCHAR(255) NOT NULL,
    description TEXT NULL,
    input_payload JSON NULL,
    expected_output TEXT NULL,
    status VARCHAR(64) NOT NULL,
    requires_confirmation BOOLEAN NOT NULL DEFAULT FALSE,
    depends_on_step_id UUID NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE IF NOT EXISTS step_execution (
    id UUID PRIMARY KEY,
    task_id UUID NOT NULL,
    step_id UUID NOT NULL,
    attempt_no INTEGER NOT NULL,
    executor_type VARCHAR(32) NOT NULL,
    tool_name VARCHAR(128) NULL,
    status VARCHAR(64) NOT NULL,
    input_payload JSON NULL,
    output_payload JSON NULL,
    error_message TEXT NULL,
    started_at TIMESTAMP WITH TIME ZONE NOT NULL,
    finished_at TIMESTAMP WITH TIME ZONE NULL,
    duration_ms BIGINT NULL
);

CREATE TABLE IF NOT EXISTS source_document (
    id UUID PRIMARY KEY,
    task_id UUID NOT NULL,
    step_id UUID NULL,
    source_type VARCHAR(64) NOT NULL,
    url TEXT NULL,
    domain VARCHAR(255) NULL,
    title VARCHAR(512) NULL,
    snippet TEXT NULL,
    raw_content TEXT NULL,
    content_hash VARCHAR(128) NULL,
    language VARCHAR(32) NULL,
    fetch_status VARCHAR(64) NOT NULL,
    relevance_score DOUBLE NULL,
    citation_ready BOOLEAN NOT NULL DEFAULT FALSE,
    metadata JSON NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE IF NOT EXISTS research_report (
    id UUID PRIMARY KEY,
    task_id UUID NOT NULL UNIQUE,
    version INTEGER NOT NULL,
    summary TEXT NOT NULL,
    key_findings JSON NULL,
    final_recommendation TEXT NULL,
    report_markdown TEXT NULL,
    report_json JSON NULL,
    status VARCHAR(64) NOT NULL,
    generated_at TIMESTAMP WITH TIME ZONE NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE IF NOT EXISTS task_event_log (
    id UUID PRIMARY KEY,
    task_id UUID NOT NULL,
    step_id UUID NULL,
    event_type VARCHAR(64) NOT NULL,
    event_message TEXT NOT NULL,
    event_payload JSON NULL,
    operator_type VARCHAR(32) NOT NULL,
    operator_id VARCHAR(128) NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE IF NOT EXISTS human_confirmation (
    id UUID PRIMARY KEY,
    task_id UUID NOT NULL,
    step_id UUID NULL,
    confirmation_type VARCHAR(64) NOT NULL,
    status VARCHAR(64) NOT NULL,
    request_message TEXT NOT NULL,
    response_message TEXT NULL,
    requested_at TIMESTAMP WITH TIME ZONE NOT NULL,
    responded_at TIMESTAMP WITH TIME ZONE NULL,
    requested_by VARCHAR(128) NULL,
    responded_by VARCHAR(128) NULL
);

-- 场景⑤：操作审计表（第 9 张表）——"谁、何时、干了什么"
-- 与 task_event_log 的分工：那边 = 业务事件流（任务发生了什么）；这边 = 责任审计流（谁按的按钮）
CREATE TABLE IF NOT EXISTS audit_log (
    id UUID PRIMARY KEY,
    actor VARCHAR(128) NOT NULL,
    action VARCHAR(64) NOT NULL,
    target_type VARCHAR(64) NULL,
    target_id VARCHAR(64) NULL,
    result VARCHAR(16) NOT NULL,
    error_message VARCHAR(512) NULL,
    detail VARCHAR(512) NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

-- 审计查询主路径：按时间倒序翻最新操作（排查的第一动作）
CREATE INDEX IF NOT EXISTS idx_audit_log_created_at ON audit_log (created_at);
-- 按操作名筛选（如"所有取消操作"）
CREATE INDEX IF NOT EXISTS idx_audit_log_action ON audit_log (action);

-- ============================================================
-- 请求管线练习表（request-pipline · SP11）：DTO → PO → DB → VO 的落点
-- dev 环境 flyway.enabled=false，建表由本文件（spring.sql.init）负责
-- ============================================================
CREATE TABLE IF NOT EXISTS request_pipline (
    id           UUID PRIMARY KEY,
    request_id   VARCHAR(64)  NOT NULL,
    request_type VARCHAR(16)  NOT NULL,
    description  VARCHAR(512) NOT NULL,
    create_time  TIMESTAMP WITH TIME ZONE NOT NULL,
    update_time  TIMESTAMP WITH TIME ZONE NULL
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_request_pipline_request_id ON request_pipline (request_id);

-- ============================================================
-- L1 标签域最小CRUD（L4 新增 version 乐观锁字段）
-- ============================================================
CREATE TABLE IF NOT EXISTS l1_tag (
    id UUID PRIMARY KEY,
    name VARCHAR(255) NOT NULL,
    description TEXT NULL,
    status VARCHAR(32) NOT NULL,
    version INT NOT NULL DEFAULT 0,
    create_time TIMESTAMP WITH TIME ZONE NOT NULL,
    update_time TIMESTAMP WITH TIME ZONE NULL
);

ALTER TABLE l1_tag ADD COLUMN IF NOT EXISTS version INT NOT NULL DEFAULT 0;

CREATE UNIQUE INDEX IF NOT EXISTS idx_l1_tag_name ON l1_tag (name);
CREATE INDEX IF NOT EXISTS uk_l1_tag_name ON l1_tag (status);

-- ============================================================
-- L4 幂等记录表（Idempotency-Key：防重复提交）
-- ============================================================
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

-- 查"标签下的任务"走这个索引（tag_id 为条件）
CREATE INDEX IF NOT EXISTS idx_task_tag_tag_id ON task_tag (tag_id);

-- ============================================================
-- L6 标签事件消费幂等去重与死信记录表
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

-- ============================================================
-- A1 安全认证与鉴权实战（用户表 + 机密笔记表）
-- ============================================================
CREATE TABLE IF NOT EXISTS sec_user (
    id            UUID PRIMARY KEY,
    username      VARCHAR(64)  NOT NULL,
    password_hash VARCHAR(128) NOT NULL,
    roles         VARCHAR(256) NOT NULL,
    permissions   VARCHAR(512) NOT NULL,
    tenant_id     VARCHAR(64)  NOT NULL DEFAULT 't1',
    token_version INT          NOT NULL DEFAULT 1,
    enabled       BOOLEAN      NOT NULL DEFAULT TRUE,
    create_time   TIMESTAMP WITH TIME ZONE NOT NULL,
    update_time   TIMESTAMP WITH TIME ZONE NULL
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_sec_user_username ON sec_user (username);

CREATE TABLE IF NOT EXISTS sec_note (
    id          UUID PRIMARY KEY,
    owner_id    UUID         NOT NULL,
    owner_name  VARCHAR(64)  NOT NULL,
    tenant_id   VARCHAR(64)  NOT NULL DEFAULT 't1',
    title       VARCHAR(200) NOT NULL,
    content     TEXT         NOT NULL,
    create_time TIMESTAMP WITH TIME ZONE NOT NULL,
    update_time TIMESTAMP WITH TIME ZONE NULL
);

CREATE INDEX IF NOT EXISTS idx_sec_note_owner_id ON sec_note (owner_id);
CREATE INDEX IF NOT EXISTS idx_sec_note_tenant_id ON sec_note (tenant_id);

-- ============================================================
-- A4 分布式事务 —— Transactional Outbox 本地消息表（与 V9 同步）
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

-- ============================================================
-- A9 AI + Java Agent 生产化加分项（RAG 知识分块表 + Token 审计表，与 V10 同步）
-- ============================================================
CREATE TABLE IF NOT EXISTS a9_rag_chunk (
    id             UUID         PRIMARY KEY,
    doc_id         VARCHAR(64)  NOT NULL,
    doc_title      VARCHAR(200) NOT NULL,
    chunk_index    INT          NOT NULL,
    content        TEXT         NOT NULL,
    embedding_json TEXT         NOT NULL,
    token_count    INT          NOT NULL,
    created_at     TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_a9_rag_chunk_doc_idx ON a9_rag_chunk (doc_id, chunk_index);
CREATE INDEX IF NOT EXISTS idx_a9_rag_chunk_created_at ON a9_rag_chunk (created_at);

CREATE TABLE IF NOT EXISTS a9_llm_token_audit (
    id                 UUID             PRIMARY KEY,
    user_id            VARCHAR(64)      NOT NULL,
    trace_id           VARCHAR(64)      NULL,
    requested_model    VARCHAR(64)      NOT NULL,
    actual_model       VARCHAR(64)      NOT NULL,
    degraded           BOOLEAN          NOT NULL DEFAULT FALSE,
    prompt_tokens      INT              NOT NULL,
    completion_tokens  INT              NOT NULL,
    total_tokens       INT              NOT NULL,
    estimated_cost_usd DOUBLE PRECISION NOT NULL,
    status             VARCHAR(32)      NOT NULL,
    created_at         TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_a9_token_audit_user_created ON a9_llm_token_audit (user_id, created_at);
