-- 出货检验不合格、但没有冻结的数量（mes_inspection.unfrozen_qty），在检验单中提示核对库存并重新拣货。可重复执行

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_inspection' AND column_name = 'unfrozen_qty'),
    'SELECT 1', 'ALTER TABLE mes_inspection ADD COLUMN unfrozen_qty DECIMAL(18, 4) NOT NULL DEFAULT 0 COMMENT ''出货检验不合格、但没有冻结的数量（库存已被占用，或已不在拣货中）'' AFTER revoked_qty');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
