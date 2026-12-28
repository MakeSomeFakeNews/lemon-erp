-- 倒冲领料：物料计划属性增加倒冲和倒冲仓库，工单领料单记录来源的完工入库单。可重复执行

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_material_plan' AND column_name = 'backflush'),
    'SELECT 1', 'ALTER TABLE mes_material_plan ADD COLUMN backflush TINYINT NOT NULL DEFAULT 0 COMMENT ''1 倒冲：作为工单用料时不需要领料，完工入库时从倒冲仓库自动扣减'' AFTER fqc_required');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_material_plan' AND column_name = 'backflush_warehouse_id'),
    'SELECT 1', 'ALTER TABLE mes_material_plan ADD COLUMN backflush_warehouse_id BIGINT DEFAULT NULL COMMENT ''倒冲仓库（线边仓）'' AFTER backflush');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_wo_doc' AND column_name = 'backflush_doc_id'),
    'SELECT 1', 'ALTER TABLE mes_wo_doc ADD COLUMN backflush_doc_id BIGINT DEFAULT NULL COMMENT ''倒冲领料：自动生成它的完工入库单，手工领料为空'' AFTER stock_cost_adjust');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
