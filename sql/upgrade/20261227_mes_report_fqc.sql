-- 报工关联成品检验单，撤销报工后原检验合格数不再用于完工入库。已有报工没有关联，已有检验单的撤销数量为 0。可重复执行

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_inspection' AND column_name = 'revoked_qty'),
    'SELECT 1', 'ALTER TABLE mes_inspection ADD COLUMN revoked_qty DECIMAL(18, 4) NOT NULL DEFAULT 0 COMMENT ''成品检验送检后又撤销报工的数量，不再用于完工入库'' AFTER inspect_qty');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_report' AND column_name = 'fqc_inspection_id'),
    'SELECT 1', 'ALTER TABLE mes_report ADD COLUMN fqc_inspection_id BIGINT DEFAULT NULL COMMENT ''末道工序的合格数量由哪张成品检验单检验'' AFTER shift_id');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
