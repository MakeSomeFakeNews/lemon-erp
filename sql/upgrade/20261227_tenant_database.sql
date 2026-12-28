-- 租户独立数据库：租户增加隔离方式（已有租户都是共享数据库），新增连接信息表。

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'sys_tenant' AND column_name = 'isolation'),
    'SELECT 1', 'ALTER TABLE sys_tenant ADD COLUMN isolation VARCHAR(16) NOT NULL DEFAULT ''SHARED'' COMMENT ''数据隔离方式 SHARED共享数据库（按 tenant_id 隔离） DATABASE独立数据库（连接信息见 sys_tenant_database），开通后不能修改'' AFTER admin_user_id');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

CREATE TABLE IF NOT EXISTS sys_tenant_database (
    id          BIGINT       NOT NULL COMMENT '租户ID',
    host        VARCHAR(255) NOT NULL DEFAULT '' COMMENT '服务器地址，空字符串表示与平台库在同一台服务器',
    port        INT          NOT NULL DEFAULT 0 COMMENT '端口，0 为默认端口',
    db_name     VARCHAR(64)  NOT NULL COMMENT '数据库名',
    username    VARCHAR(64)           DEFAULT NULL COMMENT '账号，为空时用平台库的账号和密码',
    password    VARCHAR(512)          DEFAULT NULL COMMENT '密码（加密，SecretCipher）',
    create_time DATETIME              DEFAULT NULL COMMENT '创建时间',
    update_time DATETIME              DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_tenant_database (host, port, db_name)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '租户独立数据库';
