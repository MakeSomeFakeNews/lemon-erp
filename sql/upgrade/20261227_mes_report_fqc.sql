-- 检验单记录送检后撤销报工的数量，这部分不再用于完工入库。已有检验单为 0。可重复执行

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_inspection' AND column_name = 'revoked_qty'),
    'SELECT 1', 'ALTER TABLE mes_inspection ADD COLUMN revoked_qty DECIMAL(18, 4) NOT NULL DEFAULT 0 COMMENT ''成品检验对应的报工已撤销的数量，不再用于完工入库'' AFTER inspect_qty');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
