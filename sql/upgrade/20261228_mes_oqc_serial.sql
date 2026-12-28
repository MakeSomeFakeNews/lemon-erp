-- 出货检验的实物台账按序列号逐件记录（mes_oqc_lot.serial_no）。可重复执行

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_oqc_lot' AND column_name = 'serial_no'),
    'SELECT 1', 'ALTER TABLE mes_oqc_lot ADD COLUMN serial_no VARCHAR(64) NOT NULL DEFAULT '''' COMMENT ''序列号，序列号管理的物料每件一行，未启用为空串'' AFTER batch_no');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
