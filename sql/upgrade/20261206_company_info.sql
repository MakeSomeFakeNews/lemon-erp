-- ====================================================
-- 企业信息与纳税人类型、会计制度（issue #146）。可重复执行，与其他脚本没有依赖
-- 1. 新表 sys_company（每个租户一行：企业名称、纳税人识别号、法定代表人、注册地址、电话、开户行、银行账号、纳税人类型、会计制度）。
--    已有租户（含平台）各建一行：一般纳税人、企业会计准则，不改变现有行为；企业名称取原打印模板「通用设置」中填写的公司名称，
--    没有填写的为空（打印仍按原来的规则取租户名称 / 系统名称），迁移后删除打印模板中的通用设置（_common）
-- 2. 出入库单「进项税额计入成本」（scm_trade_doc.tax_in_cost）、应收应付单「生成时为小规模纳税人」（fin_bill.small_scale），
--    已有单据都是 0（一般纳税人口径）
-- 3. 会计科目：各租户在 2221 应交税费下增加 222108「应交增值税（小规模纳税人）」（已有该编码时跳过；2221 是末级且已使用时跳过）
-- 4. 菜单「企业信息」（系统管理，sys:company:list / sys:company:edit），包含业务参数的套餐加入；普通用户只读，
--    其他租户有业务参数的管理员加入（按角色编码，非平台租户以套餐为上限）
-- 升级后清空「用户权限」缓存（login:perms:*）
-- ====================================================
SET NAMES utf8mb4;

-- ---------------------------------------------------- 1. 企业信息

CREATE TABLE IF NOT EXISTS sys_company (
    id                  BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id           BIGINT       NOT NULL DEFAULT 1 COMMENT '租户ID',
    name                VARCHAR(128)          DEFAULT NULL COMMENT '企业名称（营业执照全称），为空时打印等使用租户名称',
    tax_no              VARCHAR(32)           DEFAULT NULL COMMENT '纳税人识别号 / 统一社会信用代码',
    legal_person        VARCHAR(64)           DEFAULT NULL COMMENT '法定代表人',
    address             VARCHAR(255)          DEFAULT NULL COMMENT '注册地址',
    phone               VARCHAR(64)           DEFAULT NULL COMMENT '电话',
    bank_name           VARCHAR(128)          DEFAULT NULL COMMENT '开户行',
    bank_account        VARCHAR(64)           DEFAULT NULL COMMENT '银行账号',
    taxpayer_type       VARCHAR(16)  NOT NULL DEFAULT 'GENERAL' COMMENT '纳税人类型 GENERAL一般纳税人 SMALL小规模纳税人（进项税额计入成本）',
    accounting_standard VARCHAR(16)  NOT NULL DEFAULT 'ENTERPRISE' COMMENT '会计制度 ENTERPRISE企业会计准则 SMALL_BUSINESS小企业会计准则（决定科目表，有凭证后不能切换）',
    create_time         DATETIME              DEFAULT NULL COMMENT '创建时间',
    update_time         DATETIME              DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_company_tenant (tenant_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '企业信息（每个租户一行）：名称、税号、开票信息、纳税人类型、会计制度';

-- 平台和已有租户：名称取打印模板通用设置中的公司名称（JSON 的 companyName），没有为空
INSERT INTO sys_company (tenant_id, name, taxpayer_type, accounting_standard, create_time, update_time)
SELECT t.id,
       (SELECT NULLIF(TRIM(JSON_UNQUOTE(JSON_EXTRACT(p.config, '$.companyName'))), '')
        FROM sys_print_template p
        WHERE p.tenant_id = t.id AND p.template_key = '_common' AND JSON_VALID(p.config)
        ORDER BY p.id LIMIT 1),
       'GENERAL', 'ENTERPRISE', NOW(), NOW()
FROM (SELECT 1 AS id UNION SELECT id FROM sys_tenant) t
WHERE NOT EXISTS (SELECT 1 FROM sys_company c WHERE c.tenant_id = t.id);

-- 公司名称已迁移到企业信息，删除打印模板中的通用设置
DELETE FROM sys_print_template
WHERE template_key = '_common'
  AND EXISTS (SELECT 1 FROM sys_company c WHERE c.tenant_id = sys_print_template.tenant_id);

-- ---------------------------------------------------- 2. 出入库单、应收应付单记录纳税人类型

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'scm_trade_doc' AND COLUMN_NAME = 'tax_in_cost');
SET @s = IF(@c = 0, 'ALTER TABLE scm_trade_doc ADD COLUMN tax_in_cost TINYINT NOT NULL DEFAULT 0 COMMENT ''进项税额计入成本 1是：审核时企业为小规模纳税人的采购入库 / 退货，入库成本、成本核算、应付凭证按含税金额'' AFTER post_time', 'SELECT 1');
PREPARE stmt FROM @s;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'fin_bill' AND COLUMN_NAME = 'small_scale');
SET @s = IF(@c = 0, 'ALTER TABLE fin_bill ADD COLUMN small_scale TINYINT NOT NULL DEFAULT 0 COMMENT ''生成时企业为小规模纳税人 1是：凭证中进项税额计入存货 / 资产 / 费用，销项税额记应交增值税（小规模纳税人）'' AFTER remark', 'SELECT 1');
PREPARE stmt FROM @s;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ---------------------------------------------------- 3. 科目 222108 应交增值税（小规模纳税人）

-- 工作表用普通表（MySQL 同一语句中不能多次引用临时表、INSERT 不能同时查询目标表的子查询），用完删除
DROP TABLE IF EXISTS tmp_vat_parent;
CREATE TABLE tmp_vat_parent AS
SELECT p.tenant_id, p.id
FROM fin_account p
WHERE p.code = '2221'
  AND NOT EXISTS (SELECT 1 FROM fin_account x WHERE x.tenant_id = p.tenant_id AND x.code = '222108')
  AND (EXISTS (SELECT 1 FROM fin_account c WHERE c.parent_id = p.id)
       OR (NOT EXISTS (SELECT 1 FROM fin_voucher_entry e WHERE e.account_id = p.id)
           AND NOT EXISTS (SELECT 1 FROM fin_account_opening o WHERE o.account_id = p.id)));

INSERT INTO fin_account (tenant_id, code, name, parent_id, category, direction, status, create_time, update_time)
SELECT p.tenant_id, '222108', '应交增值税（小规模纳税人）', p.id, 'LIABILITY', 'CREDIT', 1, NOW(), NOW()
FROM tmp_vat_parent p;

DROP TABLE IF EXISTS tmp_vat_parent;

-- ---------------------------------------------------- 4. 菜单「企业信息」

INSERT INTO sys_menu (id, parent_id, name, type, path, component, perms, icon, sort, visible, status, create_time, update_time)
SELECT g.id, g.parent_id, g.name, g.type, g.path, g.component, g.perms, g.icon, g.sort, 1, 1, NOW(), NOW()
FROM (
    SELECT 355 AS id, 1 AS parent_id, '企业信息' AS name, 'C' AS type, 'company' AS path, 'system/company/index' AS component,
           'sys:company:list' AS perms, 'ContactsOutlined' AS icon, 12 AS sort
    UNION ALL SELECT 3550, 355, '企业信息修改', 'F', NULL, NULL, 'sys:company:edit', NULL, 1
) g
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.id = g.id);

-- 套餐：包含「业务参数」（346）的套餐加入企业信息及其按钮
INSERT INTO sys_tenant_package_menu (package_id, menu_id)
SELECT p.package_id, g.menu_id
FROM (SELECT DISTINCT package_id FROM sys_tenant_package_menu WHERE menu_id = 346) p
JOIN (SELECT 355 AS menu_id UNION ALL SELECT 3550) g ON 1 = 1
WHERE NOT EXISTS (SELECT 1 FROM sys_tenant_package_menu x WHERE x.package_id = p.package_id AND x.menu_id = g.menu_id);

-- 内置角色（按角色编码）：普通用户只读（系统管理模块 1 已授权）
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.id, 355
FROM sys_role r
WHERE r.code = 'common'
  AND (r.tenant_id = 1
       OR EXISTS (SELECT 1 FROM sys_tenant t WHERE t.id = r.tenant_id AND t.package_id IS NULL)
       OR EXISTS (SELECT 1 FROM sys_tenant t JOIN sys_tenant_package_menu pm ON pm.package_id = t.package_id
                  WHERE t.id = r.tenant_id AND pm.menu_id = 355))
  AND EXISTS (SELECT 1 FROM sys_role_menu y WHERE y.role_id = r.id AND y.menu_id = 346)
  AND NOT EXISTS (SELECT 1 FROM sys_role_menu x WHERE x.role_id = r.id AND x.menu_id = 355);

-- 其他租户的管理员（菜单与套餐一致）：有业务参数的加企业信息及其按钮
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.id, g.menu_id
FROM sys_role r
JOIN (SELECT 355 AS menu_id UNION ALL SELECT 3550) g ON 1 = 1
WHERE r.code = 'admin' AND r.tenant_id <> 1
  AND EXISTS (SELECT 1 FROM sys_role_menu y WHERE y.role_id = r.id AND y.menu_id = 346)
  AND NOT EXISTS (SELECT 1 FROM sys_role_menu x WHERE x.role_id = r.id AND x.menu_id = g.menu_id);
