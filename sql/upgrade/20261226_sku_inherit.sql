-- #206 多规格物料生成的 SKU 补上款式的品牌、产品类型、单位重量和单位体积。只填空值，已单独维护的不变。
SET NAMES utf8mb4;
UPDATE wms_material s
    JOIN wms_material t ON t.id = s.template_id AND t.tenant_id = s.tenant_id
SET s.brand = COALESCE(s.brand, t.brand),
    s.product_type = COALESCE(s.product_type, t.product_type),
    s.weight = COALESCE(s.weight, t.weight),
    s.volume = COALESCE(s.volume, t.volume)
WHERE (s.brand IS NULL AND t.brand IS NOT NULL)
   OR (s.product_type IS NULL AND t.product_type IS NOT NULL)
   OR (s.weight IS NULL AND t.weight IS NOT NULL)
   OR (s.volume IS NULL AND t.volume IS NOT NULL);
