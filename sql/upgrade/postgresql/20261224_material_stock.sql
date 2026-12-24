-- #202 旧物料保留库存管理。
ALTER TABLE wms_material ADD COLUMN IF NOT EXISTS is_virtual SMALLINT NOT NULL DEFAULT 0;
COMMENT ON COLUMN wms_material.is_virtual IS '库存属性 0库存型 1非库存型（只参与销售，不扣库存或结转库存成本）';
