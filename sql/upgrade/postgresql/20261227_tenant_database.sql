-- 租户独立数据库：租户增加隔离方式（已有租户都是共享数据库），新增连接信息表。
ALTER TABLE sys_tenant ADD COLUMN IF NOT EXISTS isolation VARCHAR(16) NOT NULL DEFAULT 'SHARED';
COMMENT ON COLUMN sys_tenant.isolation IS '数据隔离方式 SHARED共享数据库（按 tenant_id 隔离） DATABASE独立数据库（连接信息见 sys_tenant_database），开通后不能修改';
CREATE TABLE IF NOT EXISTS sys_tenant_database (
    id          BIGINT       NOT NULL,
    host        VARCHAR(255) NOT NULL DEFAULT '',
    port        INT          NOT NULL DEFAULT 0,
    db_name     VARCHAR(64)  NOT NULL,
    username    VARCHAR(64)           DEFAULT NULL,
    password    VARCHAR(512)          DEFAULT NULL,
    create_time TIMESTAMP             DEFAULT NULL,
    update_time TIMESTAMP             DEFAULT NULL,
    PRIMARY KEY (id)
);
CREATE UNIQUE INDEX IF NOT EXISTS sys_tenant_database_uk_tenant_database ON sys_tenant_database (host, port, db_name);
COMMENT ON TABLE sys_tenant_database IS '租户独立数据库';
COMMENT ON COLUMN sys_tenant_database.id IS '租户ID';
COMMENT ON COLUMN sys_tenant_database.host IS '服务器地址，空字符串表示与平台库在同一台服务器';
COMMENT ON COLUMN sys_tenant_database.port IS '端口，0 为默认端口';
COMMENT ON COLUMN sys_tenant_database.db_name IS '数据库名';
COMMENT ON COLUMN sys_tenant_database.username IS '账号，为空时用平台库的账号和密码';
COMMENT ON COLUMN sys_tenant_database.password IS '密码（加密，SecretCipher）';
COMMENT ON COLUMN sys_tenant_database.create_time IS '创建时间';
COMMENT ON COLUMN sys_tenant_database.update_time IS '更新时间';
