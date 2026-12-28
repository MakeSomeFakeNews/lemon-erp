-- 检验单记录录入时该批次各库位的拣货数量（mes_inspection.pick_snapshot），确认前重新拣货的检验单失效。
-- 执行过早期开发版 20261228_mes_oqc_lot.sql 的库删除 pick_location_ids。可重复执行

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_inspection' AND column_name = 'pick_snapshot'),
    'SELECT 1', 'ALTER TABLE mes_inspection ADD COLUMN pick_snapshot TEXT DEFAULT NULL COMMENT ''出货检验录入时该批次各库位的拣货数量（库位:数量，逗号分隔），与现在的拣货不一致时检验单失效'' AFTER batch_no');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_inspection' AND column_name = 'pick_location_ids'),
    'ALTER TABLE mes_inspection DROP COLUMN pick_location_ids', 'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
