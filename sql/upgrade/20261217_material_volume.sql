-- 物料基本单位体积，历史物料不自动估算
SET NAMES utf8mb4;
SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'wms_material' AND column_name = 'volume'),
    'SELECT 1', 'ALTER TABLE wms_material ADD COLUMN volume         DECIMAL(18, 6)         DEFAULT NULL COMMENT ''单位体积（立方米 / 基本单位）'' AFTER product_type');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
