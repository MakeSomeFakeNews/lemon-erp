-- MRP 分时段计算：运算记录的时段、结果中需要催交的在途。可重复执行

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_mrp_run' AND column_name = 'bucket'),
    'SELECT 1', 'ALTER TABLE mes_mrp_run ADD COLUMN bucket VARCHAR(8) NOT NULL DEFAULT ''NONE'' COMMENT ''时段 NONE合并计算 DAY按天 WEEK按周'' AFTER sources');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_mrp_result' AND column_name = 'late_qty'),
    'SELECT 1', 'ALTER TABLE mes_mrp_result ADD COLUMN late_qty DECIMAL(18, 4) NOT NULL DEFAULT 0 COMMENT ''晚于需求到货、需要催交的在途（分时段运算），已抵扣净需求'' AFTER scheduled_qty');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_mrp_result' AND column_name = 'late_date'),
    'SELECT 1', 'ALTER TABLE mes_mrp_result ADD COLUMN late_date DATE DEFAULT NULL COMMENT ''需催交的在途中最晚的预计到货日期'' AFTER late_qty');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_mrp_result' AND column_name = 'late_docs'),
    'SELECT 1', 'ALTER TABLE mes_mrp_result ADD COLUMN late_docs VARCHAR(255) DEFAULT NULL COMMENT ''需催交的采购订单号 / 工单号，逗号分隔'' AFTER late_date');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
