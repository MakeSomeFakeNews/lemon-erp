-- 生产分班次：班次、工作中心的班次，派工和报工的班次。可重复执行

CREATE TABLE IF NOT EXISTS mes_shift (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id BIGINT NOT NULL DEFAULT 1 COMMENT '租户ID',
    name VARCHAR(32) NOT NULL COMMENT '班次名称，如 早班',
    start_time TIME NOT NULL COMMENT '开始时间',
    end_time TIME NOT NULL COMMENT '结束时间，不晚于开始时间时跨零点',
    hours DECIMAL(5, 2) NOT NULL COMMENT '每个资源的可用工时（扣除休息）',
    sort INT NOT NULL DEFAULT 0 COMMENT '排序',
    create_time DATETIME DEFAULT NULL COMMENT '创建时间',
    update_time DATETIME DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '生产班次';

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_work_center' AND column_name = 'shift_ids'),
    'SELECT 1', 'ALTER TABLE mes_work_center ADD COLUMN shift_ids VARCHAR(255) DEFAULT NULL COMMENT ''班次ID，逗号分隔，为空不分班次；有班次时每日工时为各班次工时之和'' AFTER work_days');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_dispatch' AND column_name = 'shift_id'),
    'SELECT 1', 'ALTER TABLE mes_dispatch ADD COLUMN shift_id BIGINT DEFAULT NULL COMMENT ''班次，不指定为空'' AFTER plan_date');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_report' AND column_name = 'shift_id'),
    'SELECT 1', 'ALTER TABLE mes_report ADD COLUMN shift_id BIGINT DEFAULT NULL COMMENT ''班次，工作中心不分班次时为空'' AFTER dispatch_id');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
