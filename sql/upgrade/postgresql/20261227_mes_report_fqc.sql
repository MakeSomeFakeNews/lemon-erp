-- 报工关联成品检验单，撤销报工后原检验合格数不再用于完工入库。已有报工没有关联，已有检验单的撤销数量为 0。可重复执行

ALTER TABLE mes_inspection ADD COLUMN IF NOT EXISTS revoked_qty NUMERIC(18, 4) NOT NULL DEFAULT 0;
COMMENT ON COLUMN mes_inspection.revoked_qty IS '成品检验送检后又撤销报工的数量，不再用于完工入库';
ALTER TABLE mes_report ADD COLUMN IF NOT EXISTS fqc_inspection_id BIGINT DEFAULT NULL;
COMMENT ON COLUMN mes_report.fqc_inspection_id IS '末道工序的合格数量由哪张成品检验单检验';
