-- #202 按库存属性区分库存型与非库存型。旧物料全部保留库存管理，产品类型不决定库存属性。
SET NAMES utf8mb4;
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'wms_material' AND column_name = 'is_virtual'),
    'SELECT 1', 'ALTER TABLE wms_material ADD COLUMN is_virtual TINYINT NOT NULL DEFAULT 0 COMMENT ''库存属性 0库存型 1非库存型（只参与销售，不扣库存或结转库存成本）'' AFTER product_type');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
