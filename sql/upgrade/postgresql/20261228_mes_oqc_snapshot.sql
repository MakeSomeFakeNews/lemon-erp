-- 检验单记录录入时该批次各库位的拣货数量（mes_inspection.pick_snapshot），确认前重新拣货的检验单失效。
-- 执行过早期开发版 20261228_mes_oqc_lot.sql 的库删除 pick_location_ids。可重复执行

ALTER TABLE mes_inspection ADD COLUMN IF NOT EXISTS pick_snapshot TEXT DEFAULT NULL;
COMMENT ON COLUMN mes_inspection.pick_snapshot IS '出货检验录入时该批次各库位的拣货数量（库位:数量，逗号分隔），与现在的拣货不一致时检验单失效';
ALTER TABLE mes_inspection DROP COLUMN IF EXISTS pick_location_ids;
