-- ============================================================
-- A1 安全认证与鉴权实战（Spring Security 6 + JWT + RBAC + 防水平越权）
-- ============================================================

-- 1. 安全用户表（演示 BCrypt 密码存储、RBAC 角色/权限、token_version 强制下线、多租户隔离）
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

-- 2. 受保护的机密笔记表（演示行级归属校验：防止水平越权 IDOR 与跨租户越权）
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
