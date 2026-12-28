-- 出货检验的实物台账按序列号逐件记录（mes_oqc_lot.serial_no）。可重复执行

ALTER TABLE mes_oqc_lot ADD COLUMN IF NOT EXISTS serial_no VARCHAR(64) NOT NULL DEFAULT '';
COMMENT ON COLUMN mes_oqc_lot.serial_no IS '序列号，序列号管理的物料每件一行，未启用为空串';
