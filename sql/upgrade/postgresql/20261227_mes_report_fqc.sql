-- 检验单记录送检后撤销报工的数量，这部分不再用于完工入库。已有检验单为 0。可重复执行

ALTER TABLE mes_inspection ADD COLUMN IF NOT EXISTS revoked_qty NUMERIC(18, 4) NOT NULL DEFAULT 0;
COMMENT ON COLUMN mes_inspection.revoked_qty IS '成品检验对应的报工已撤销的数量，不再用于完工入库';
