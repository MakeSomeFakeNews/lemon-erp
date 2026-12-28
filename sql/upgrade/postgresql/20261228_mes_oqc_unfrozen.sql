-- 出货检验不合格、但没有冻结的数量（mes_inspection.unfrozen_qty），在检验单中提示核对库存并重新拣货。可重复执行

ALTER TABLE mes_inspection ADD COLUMN IF NOT EXISTS unfrozen_qty DECIMAL(18, 4) NOT NULL DEFAULT 0;
COMMENT ON COLUMN mes_inspection.unfrozen_qty IS '出货检验不合格、但没有冻结的数量（库存已被占用，或已不在拣货中）';
