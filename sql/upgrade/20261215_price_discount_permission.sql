-- ====================================================
-- 价格折扣、重量、产品类型、客户执行价有效期与业务权限（issue #160）。可重复执行，与其他脚本没有依赖
-- 1. 明细行折扣：订单明细 discount_rate / discount_amount（行折扣率、行折扣额），订单 line_discount（行折扣合计）；
--    出入库单明细 orig_price / discount_rate / discount_amount，出入库单 line_discount；出入库草稿明细 discount_rate / discount_amount。
--    已有单据没有行折扣（折扣额为 0），金额不变
-- 2. 重量：物料 weight（单位重量，千克 / 基本单位），订单、出入库单明细 weight、表头 total_weight。已有单据的重量为 0（不回填）
-- 3. 产品类型：物料 product_type（业务字典 wms_product_type，平台和已有租户各一份：标准品、定制品、配件、服务）
-- 4. 客户执行价有效期：scm_customer_price.begin_date / end_date（已有的为空，即长期有效），去掉 客户 × 物料 的唯一约束
--    （同一客户同一物料可有多段不重叠的价格，由程序校验），改为普通索引；系统字典「执行价有效状态」scm_price_validity
-- 5. 价格控制方式增加「需审批」APPROVE（系统字典 scm_price_control_mode）
-- 6. 按钮权限：销售订单「修改销售单价」「修改销售折扣」「允许低于最低售价」「允许低于成本价」「销售订单反审核」、采购订单「采购订单反审核」、
--    采购入库 / 采购退货 / 销售出库 / 销售退货的「草稿删除」。按已有权限授权以保持原有行为：有销售订单新增或销售出库新增的角色加修改单价、
--    修改折扣；有审核的加反审核（反审核原来与审核共用权限）；有新增的加对应的草稿删除（原来与新增共用权限）；角色编码为 gm、admin 且有
--    销售订单审核的加两个豁免权限。套餐按同样的规则加入
-- 升级后清空「用户权限」「字典数据」缓存（login:perms:*、dict:*）
-- ====================================================
SET NAMES utf8mb4;

-- ---------------------------------------------------- 1~4. 表结构

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'wms_material' AND COLUMN_NAME = 'product_type');
SET @s = IF(@c = 0, 'ALTER TABLE wms_material ADD COLUMN product_type VARCHAR(32) DEFAULT NULL COMMENT ''产品类型(业务字典 wms_product_type)'' AFTER brand', 'SELECT 1');
PREPARE stmt FROM @s;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'wms_material' AND COLUMN_NAME = 'weight');
SET @s = IF(@c = 0, 'ALTER TABLE wms_material ADD COLUMN weight DECIMAL(18, 6) DEFAULT NULL COMMENT ''单位重量（千克 / 基本单位），单据按 数量 × 单位重量 计算重量'' AFTER product_type', 'SELECT 1');
PREPARE stmt FROM @s;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'scm_order' AND COLUMN_NAME = 'line_discount');
SET @s = IF(@c = 0, 'ALTER TABLE scm_order ADD COLUMN line_discount DECIMAL(18, 2) NOT NULL DEFAULT 0 COMMENT ''行折扣合计（含税，订单币种），已从金额中扣除'' AFTER whole_discount', 'SELECT 1');
PREPARE stmt FROM @s;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'scm_order' AND COLUMN_NAME = 'total_weight');
SET @s = IF(@c = 0, 'ALTER TABLE scm_order ADD COLUMN total_weight DECIMAL(18, 4) NOT NULL DEFAULT 0 COMMENT ''合计重量（千克）'' AFTER line_discount', 'SELECT 1');
PREPARE stmt FROM @s;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'scm_order_item' AND COLUMN_NAME = 'discount_rate');
SET @s = IF(@c = 0, 'ALTER TABLE scm_order_item ADD COLUMN discount_rate DECIMAL(5, 2) DEFAULT NULL COMMENT ''行折扣率（%，如 10 表示优惠 10%），没有行折扣时为空'' AFTER orig_price', 'SELECT 1');
PREPARE stmt FROM @s;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'scm_order_item' AND COLUMN_NAME = 'discount_amount');
SET @s = IF(@c = 0, 'ALTER TABLE scm_order_item ADD COLUMN discount_amount DECIMAL(18, 2) NOT NULL DEFAULT 0 COMMENT ''行折扣额（含税，订单币种）= round2(数量 × 原价) − round2(数量 × 折后单价)'' AFTER discount_rate', 'SELECT 1');
PREPARE stmt FROM @s;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'scm_order_item' AND COLUMN_NAME = 'weight');
SET @s = IF(@c = 0, 'ALTER TABLE scm_order_item ADD COLUMN weight DECIMAL(18, 4) NOT NULL DEFAULT 0 COMMENT ''行重量（千克）= 数量 × 物料单位重量'' AFTER discount_amount', 'SELECT 1');
PREPARE stmt FROM @s;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'scm_trade_doc' AND COLUMN_NAME = 'line_discount');
SET @s = IF(@c = 0, 'ALTER TABLE scm_trade_doc ADD COLUMN line_discount DECIMAL(18, 2) NOT NULL DEFAULT 0 COMMENT ''行折扣合计（本位币，含税）'' AFTER discount_adjust', 'SELECT 1');
PREPARE stmt FROM @s;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'scm_trade_doc' AND COLUMN_NAME = 'total_weight');
SET @s = IF(@c = 0, 'ALTER TABLE scm_trade_doc ADD COLUMN total_weight DECIMAL(18, 4) NOT NULL DEFAULT 0 COMMENT ''合计重量（千克）'' AFTER line_discount', 'SELECT 1');
PREPARE stmt FROM @s;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'scm_trade_doc_item' AND COLUMN_NAME = 'orig_price');
SET @s = IF(@c = 0, 'ALTER TABLE scm_trade_doc_item ADD COLUMN orig_price DECIMAL(18, 4) DEFAULT NULL COMMENT ''行折扣前的含税单价（本位币），没有行折扣时为空'' AFTER freight_share', 'SELECT 1');
PREPARE stmt FROM @s;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'scm_trade_doc_item' AND COLUMN_NAME = 'discount_rate');
SET @s = IF(@c = 0, 'ALTER TABLE scm_trade_doc_item ADD COLUMN discount_rate DECIMAL(5, 2) DEFAULT NULL COMMENT ''行折扣率（%），取订单明细'' AFTER orig_price', 'SELECT 1');
PREPARE stmt FROM @s;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'scm_trade_doc_item' AND COLUMN_NAME = 'discount_amount');
SET @s = IF(@c = 0, 'ALTER TABLE scm_trade_doc_item ADD COLUMN discount_amount DECIMAL(18, 2) NOT NULL DEFAULT 0 COMMENT ''本行的行折扣额（本位币，含税），按本次数量占订单行数量的比例'' AFTER discount_rate', 'SELECT 1');
PREPARE stmt FROM @s;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'scm_trade_doc_item' AND COLUMN_NAME = 'weight');
SET @s = IF(@c = 0, 'ALTER TABLE scm_trade_doc_item ADD COLUMN weight DECIMAL(18, 4) NOT NULL DEFAULT 0 COMMENT ''重量（千克）= 数量 × 物料单位重量'' AFTER discount_amount', 'SELECT 1');
PREPARE stmt FROM @s;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'scm_trade_draft_item' AND COLUMN_NAME = 'discount_rate');
SET @s = IF(@c = 0, 'ALTER TABLE scm_trade_draft_item ADD COLUMN discount_rate DECIMAL(5, 2) DEFAULT NULL COMMENT ''直接开单：行折扣率（%）'' AFTER tax_rate', 'SELECT 1');
PREPARE stmt FROM @s;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'scm_trade_draft_item' AND COLUMN_NAME = 'discount_amount');
SET @s = IF(@c = 0, 'ALTER TABLE scm_trade_draft_item ADD COLUMN discount_amount DECIMAL(18, 2) DEFAULT NULL COMMENT ''直接开单：行折扣额（含税，填了折扣率时为空）'' AFTER discount_rate', 'SELECT 1');
PREPARE stmt FROM @s;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'scm_customer_price' AND COLUMN_NAME = 'begin_date');
SET @s = IF(@c = 0, 'ALTER TABLE scm_customer_price ADD COLUMN begin_date DATE DEFAULT NULL COMMENT ''开始日期（含），为空表示不限'' AFTER remark', 'SELECT 1');
PREPARE stmt FROM @s;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'scm_customer_price' AND COLUMN_NAME = 'end_date');
SET @s = IF(@c = 0, 'ALTER TABLE scm_customer_price ADD COLUMN end_date DATE DEFAULT NULL COMMENT ''结束日期（含），为空表示长期有效'' AFTER begin_date', 'SELECT 1');
PREPARE stmt FROM @s;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 客户执行价：去掉唯一约束，改为普通索引
SET @c = (SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'scm_customer_price' AND INDEX_NAME = 'uk_customer_price');
SET @s = IF(@c > 0, 'ALTER TABLE scm_customer_price DROP INDEX uk_customer_price', 'SELECT 1');
PREPARE stmt FROM @s;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @c = (SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'scm_customer_price' AND INDEX_NAME = 'idx_customer_price_customer');
SET @s = IF(@c = 0, 'ALTER TABLE scm_customer_price ADD INDEX idx_customer_price_customer (customer_id, material_id)', 'SELECT 1');
PREPARE stmt FROM @s;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

ALTER TABLE scm_customer_price COMMENT = '客户执行价：开单默认价最优先；同一客户同一物料可有多段不重叠的有效期，开单按单据日期匹配';
ALTER TABLE scm_price_control MODIFY COLUMN control_mode VARCHAR(8) NOT NULL DEFAULT 'WARN' COMMENT '控制方式(字典 scm_price_control_mode) WARN提示 BLOCK禁止保存 APPROVE需审批（只用于最低销售价）';
ALTER TABLE scm_order_item MODIFY COLUMN orig_price DECIMAL(18, 4) DEFAULT NULL COMMENT '原价（行折扣、促销、返利抵扣前的含税单价），没有优惠时为空';

-- ---------------------------------------------------- 3. 业务字典「产品类型」

INSERT INTO sys_dict_type (id, name, type, kind, status, remark, create_time, update_time)
SELECT 231, '产品类型', 'wms_product_type', 'BUSINESS', 1, '物料的产品类型（如标准品、定制品、配件、服务），物料列表可筛选、导入导出', NOW(), NOW()
FROM (SELECT 1 AS x) d
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_type t WHERE t.type = 'wms_product_type' OR t.id = 231);
-- id 231 已被占用时按自增 ID 插入
INSERT INTO sys_dict_type (name, type, kind, status, remark, create_time, update_time)
SELECT '产品类型', 'wms_product_type', 'BUSINESS', 1, '物料的产品类型（如标准品、定制品、配件、服务），物料列表可筛选、导入导出', NOW(), NOW()
FROM (SELECT 1 AS x) d
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_type t WHERE t.type = 'wms_product_type');

-- 平台和已有租户各一份（已有的取值不覆盖）
INSERT INTO sys_dict_data (tenant_id, dict_type, dict_label, dict_value, tag_color, sort, status, create_time, update_time)
SELECT t.id, 'wms_product_type', d.dict_label, d.dict_value, d.tag_color, d.sort, 1, NOW(), NOW()
FROM (SELECT 1 AS id UNION SELECT id FROM sys_tenant) t
JOIN (
    SELECT '标准品' AS dict_label, 'STANDARD' AS dict_value, 'blue' AS tag_color, 1 AS sort
    UNION ALL SELECT '定制品', 'CUSTOM', 'purple', 2
    UNION ALL SELECT '配件', 'ACCESSORY', 'cyan', 3
    UNION ALL SELECT '服务', 'SERVICE', 'green', 4
) d ON 1 = 1
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data x WHERE x.tenant_id = t.id AND x.dict_type = 'wms_product_type' AND x.dict_value = d.dict_value);

-- ---------------------------------------------------- 4、5. 系统字典

INSERT INTO sys_dict_type (id, name, type, kind, status, remark, create_time, update_time)
SELECT 232, '执行价有效状态', 'scm_price_validity', 'SYSTEM', 1, '客户执行价按有效期与当天比较：未生效、生效中、已过期', NOW(), NOW()
FROM (SELECT 1 AS x) d
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_type t WHERE t.type = 'scm_price_validity' OR t.id = 232);
INSERT INTO sys_dict_type (name, type, kind, status, remark, create_time, update_time)
SELECT '执行价有效状态', 'scm_price_validity', 'SYSTEM', 1, '客户执行价按有效期与当天比较：未生效、生效中、已过期', NOW(), NOW()
FROM (SELECT 1 AS x) d
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_type t WHERE t.type = 'scm_price_validity');

INSERT INTO sys_dict_data (tenant_id, dict_type, dict_label, dict_value, tag_color, sort, status, builtin, create_time, update_time)
SELECT 1, g.dict_type, g.dict_label, g.dict_value, g.tag_color, g.sort, 1, 1, NOW(), NOW()
FROM (
    SELECT 'scm_price_validity' AS dict_type, '未生效' AS dict_label, 'PENDING' AS dict_value, 'blue' AS tag_color, 1 AS sort
    UNION ALL SELECT 'scm_price_validity', '生效中', 'ACTIVE', 'green', 2
    UNION ALL SELECT 'scm_price_validity', '已过期', 'EXPIRED', 'default', 3
    UNION ALL SELECT 'scm_price_control_mode', '需审批', 'APPROVE', 'purple', 3
) g
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data x WHERE x.dict_type = g.dict_type AND x.dict_value = g.dict_value AND x.tenant_id = 1);

-- ---------------------------------------------------- 6. 按钮权限

INSERT INTO sys_menu (id, parent_id, name, type, path, component, perms, icon, sort, visible, status, create_time, update_time)
SELECT g.id, g.parent_id, g.name, 'F', NULL, NULL, g.perms, NULL, g.sort, 1, 1, NOW(), NOW()
FROM (
    SELECT 14370 AS id, 143 AS parent_id, '修改销售单价' AS name, 'scm:sales:price' AS perms, 8 AS sort
    UNION ALL SELECT 14371, 143, '修改销售折扣', 'scm:sales:discount', 9
    UNION ALL SELECT 14372, 143, '允许低于最低售价', 'scm:sales:belowMinPrice', 10
    UNION ALL SELECT 14373, 143, '允许低于成本价', 'scm:sales:belowCost', 11
    UNION ALL SELECT 14374, 143, '销售订单反审核', 'scm:sales:unapprove', 12
    UNION ALL SELECT 14060, 140, '采购订单反审核', 'scm:purchase:unapprove', 7
    UNION ALL SELECT 14100, 141, '采购入库草稿删除', 'scm:purchaseIn:remove', 3
    UNION ALL SELECT 14200, 142, '采购退货草稿删除', 'scm:purchaseReturn:remove', 3
    UNION ALL SELECT 14400, 144, '销售出库草稿删除', 'scm:salesOut:remove', 3
    UNION ALL SELECT 14500, 145, '销售退货草稿删除', 'scm:salesReturn:remove', 3
) g
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.id = g.id);

-- 新按钮 ← 已有按钮（按权限标识关联，不依赖菜单 ID 是否与 init.sql 一致）
DROP TABLE IF EXISTS tmp_perm_map;
CREATE TABLE tmp_perm_map AS
SELECT b.id AS base_id, n.id AS menu_id
FROM (
    SELECT 'scm:sales:add' AS base_perm, 'scm:sales:price' AS new_perm
    UNION ALL SELECT 'scm:salesOut:add', 'scm:sales:price'
    UNION ALL SELECT 'scm:sales:add', 'scm:sales:discount'
    UNION ALL SELECT 'scm:salesOut:add', 'scm:sales:discount'
    UNION ALL SELECT 'scm:sales:approve', 'scm:sales:unapprove'
    UNION ALL SELECT 'scm:purchase:approve', 'scm:purchase:unapprove'
    UNION ALL SELECT 'scm:purchaseIn:add', 'scm:purchaseIn:remove'
    UNION ALL SELECT 'scm:purchaseReturn:add', 'scm:purchaseReturn:remove'
    UNION ALL SELECT 'scm:salesOut:add', 'scm:salesOut:remove'
    UNION ALL SELECT 'scm:salesReturn:add', 'scm:salesReturn:remove'
) p
JOIN sys_menu b ON b.perms = p.base_perm AND b.type = 'F'
JOIN sys_menu n ON n.perms = p.new_perm AND n.type = 'F';

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, g.menu_id
FROM sys_role_menu rm
JOIN tmp_perm_map g ON g.base_id = rm.menu_id
WHERE NOT EXISTS (SELECT 1 FROM sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = g.menu_id);

INSERT INTO sys_tenant_package_menu (package_id, menu_id)
SELECT DISTINCT pm.package_id, g.menu_id
FROM sys_tenant_package_menu pm
JOIN tmp_perm_map g ON g.base_id = pm.menu_id
WHERE NOT EXISTS (SELECT 1 FROM sys_tenant_package_menu x WHERE x.package_id = pm.package_id AND x.menu_id = g.menu_id);

-- 豁免权限：包含销售订单审核的套餐加入；角色编码 gm、admin 且有销售订单审核的角色加入
INSERT INTO sys_tenant_package_menu (package_id, menu_id)
SELECT DISTINCT pm.package_id, n.id
FROM sys_tenant_package_menu pm
JOIN sys_menu b ON b.id = pm.menu_id AND b.perms = 'scm:sales:approve' AND b.type = 'F'
JOIN sys_menu n ON n.perms IN ('scm:sales:belowMinPrice', 'scm:sales:belowCost') AND n.type = 'F'
WHERE NOT EXISTS (SELECT 1 FROM sys_tenant_package_menu x WHERE x.package_id = pm.package_id AND x.menu_id = n.id);

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.id, n.id
FROM sys_role r
JOIN sys_menu n ON n.perms IN ('scm:sales:belowMinPrice', 'scm:sales:belowCost') AND n.type = 'F'
WHERE r.code IN ('gm', 'admin')
  AND EXISTS (SELECT 1 FROM sys_role_menu y JOIN sys_menu b ON b.id = y.menu_id WHERE y.role_id = r.id AND b.perms = 'scm:sales:approve')
  AND NOT EXISTS (SELECT 1 FROM sys_role_menu x WHERE x.role_id = r.id AND x.menu_id = n.id);

DROP TABLE IF EXISTS tmp_perm_map;
