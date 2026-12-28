-- 倒冲领料：物料计划属性增加倒冲和倒冲仓库，工单领料单记录来源的完工入库单。可重复执行

ALTER TABLE mes_material_plan ADD COLUMN IF NOT EXISTS backflush SMALLINT NOT NULL DEFAULT 0;
COMMENT ON COLUMN mes_material_plan.backflush IS '1 倒冲：作为工单用料时不需要领料，完工入库时从倒冲仓库自动扣减';

ALTER TABLE mes_material_plan ADD COLUMN IF NOT EXISTS backflush_warehouse_id BIGINT DEFAULT NULL;
COMMENT ON COLUMN mes_material_plan.backflush_warehouse_id IS '倒冲仓库（线边仓）';

ALTER TABLE mes_wo_doc ADD COLUMN IF NOT EXISTS backflush_doc_id BIGINT DEFAULT NULL;
COMMENT ON COLUMN mes_wo_doc.backflush_doc_id IS '倒冲领料：自动生成它的完工入库单，手工领料为空';
