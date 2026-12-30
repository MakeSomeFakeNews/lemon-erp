-- ====================================================
-- 多种文件存储方式（对象存储）。可重复执行，与其他脚本没有依赖
-- 1. 新表 sys_storage_config（存储配置：S3 兼容对象存储，平台级，所有租户共用）。没有配置时仍使用本地磁盘，不改变现有行为
-- 2. 附件所在的存储 sys_attachment.storage_id（为空表示本地磁盘，已有附件都是本地磁盘）
-- 3. 菜单「系统管理 → 存储配置」（356，sys:storage:list，按钮 3560 ~ 3563），平台专属，只有超级管理员（拥有全部菜单）使用，
--    不授给其他角色、不加入租户套餐
-- 升级后清空「用户权限」缓存（login:perms:*）
-- ====================================================
SET NAMES utf8mb4;

-- ---------------------------------------------------- 1. 存储配置

CREATE TABLE IF NOT EXISTS sys_storage_config (
    id            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    name          VARCHAR(64)  NOT NULL COMMENT '名称',
    vendor        VARCHAR(16)  NOT NULL COMMENT '服务商 ALIYUN_OSS / TENCENT_COS / HUAWEI_OBS / QINIU_KODO / MINIO / AWS_S3 / OTHER',
    endpoint      VARCHAR(255) NOT NULL COMMENT '服务地址，如 https://oss-cn-hangzhou.aliyuncs.com',
    region        VARCHAR(64)           DEFAULT NULL COMMENT '区域，为空时为 us-east-1',
    bucket        VARCHAR(128) NOT NULL COMMENT '桶名称',
    access_key    VARCHAR(128) NOT NULL COMMENT 'AccessKey',
    secret_key    VARCHAR(512) NOT NULL COMMENT 'SecretKey（加密）',
    path_style    TINYINT      NOT NULL DEFAULT 0 COMMENT '路径风格访问 1是 0否（虚拟主机风格）',
    public_domain VARCHAR(100)          DEFAULT NULL COMMENT '公开访问域名（CDN），为空时公开图片经后端 /api/storage/** 转发',
    path_prefix   VARCHAR(50)           DEFAULT NULL COMMENT '对象键前缀',
    is_default    TINYINT      NOT NULL DEFAULT 0 COMMENT '是否当前使用 1是 0否，最多一个',
    used          TINYINT      NOT NULL DEFAULT 0 COMMENT '是否保存过文件 1是 0否',
    remark        VARCHAR(255)          DEFAULT NULL COMMENT '备注',
    create_time   DATETIME              DEFAULT NULL COMMENT '创建时间',
    update_time   DATETIME              DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_storage_config_name (name)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '存储配置';

-- ---------------------------------------------------- 2. 附件所在的存储

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_attachment' AND COLUMN_NAME = 'storage_id');
SET @s = IF(@c = 0, 'ALTER TABLE sys_attachment ADD COLUMN storage_id BIGINT DEFAULT NULL COMMENT ''所在存储配置（sys_storage_config），为空表示本地磁盘'' AFTER content_type', 'SELECT 1');
PREPARE stmt FROM @s;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

ALTER TABLE sys_attachment MODIFY COLUMN storage_path VARCHAR(255) NOT NULL COMMENT '存储路径：本地为相对附件目录的路径，对象存储为对象键';

-- ---------------------------------------------------- 3. 菜单「存储配置」

INSERT INTO sys_menu (id, parent_id, name, type, path, component, perms, icon, sort, visible, status, create_time, update_time)
SELECT g.id, g.parent_id, g.name, g.type, g.path, g.component, g.perms, g.icon, g.sort, 1, 1, NOW(), NOW()
FROM (
    SELECT 356 AS id, 1 AS parent_id, '存储配置' AS name, 'C' AS type, 'storage' AS path, 'system/storage/index' AS component,
           'sys:storage:list' AS perms, 'CloudUploadOutlined' AS icon, 10 AS sort
    UNION ALL SELECT 3560, 356, '存储新增', 'F', NULL, NULL, 'sys:storage:add', NULL, 1
    UNION ALL SELECT 3561, 356, '存储修改', 'F', NULL, NULL, 'sys:storage:edit', NULL, 2
    UNION ALL SELECT 3562, 356, '存储删除', 'F', NULL, NULL, 'sys:storage:remove', NULL, 3
    UNION ALL SELECT 3563, 356, '迁移本地文件', 'F', NULL, NULL, 'sys:storage:migrate', NULL, 4
) g
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.id = g.id);
