-- ====================================================
-- 物料分类「包装物」与周转材料明细科目（issue #153）。可重复执行，与其他脚本没有依赖
-- 1. 会计科目：各租户（含平台）在 1411 周转材料下增加 141101「包装物」、141102「低值易耗品」。
--    只在 1411 存在、还没有下级、并且没有被使用（凭证分录、科目期初、凭证科目设置、预算、资金账户、收支类别及各业务单据）时拆分；
--    已经使用的周转材料不能再增加下级，这些租户保持原样，包装物、低值易耗品的预置存货科目仍是 1411（程序取预置明细科目时，
--    科目表中没有就取上级科目），需要分开核算时在「会计科目」中自行处理后到「凭证科目设置 → 存货」中设置
-- 2. 物料分类：各租户（含平台）增加一级分类「包装物」（编码 PACKAGE，内置），存货科目预置为周转材料-包装物；
--    已有编码 PACKAGE 或已有同名一级分类的租户跳过（同名分类可在「凭证科目设置 → 存货」中单独设置科目）。
--    「包装材料」（PACKING，包装纸、薄膜、标签等）仍按原材料核算，不变
-- 升级后清空「字典数据」缓存（dict:*）
-- ====================================================
SET NAMES utf8mb4;

-- ---------------------------------------------------- 1. 周转材料明细科目

-- 工作表用普通表（MySQL 同一语句中不能多次引用临时表、INSERT 不能同时查询目标表的子查询），用完删除
DROP TABLE IF EXISTS tmp_turnover_parent;
CREATE TABLE tmp_turnover_parent AS
SELECT p.tenant_id, p.id, p.category, p.direction
FROM fin_account p
WHERE p.code = '1411'
  AND NOT EXISTS (SELECT 1 FROM fin_account c WHERE c.parent_id = p.id)
  AND NOT EXISTS (SELECT 1 FROM fin_voucher_entry x WHERE x.account_id = p.id)
  AND NOT EXISTS (SELECT 1 FROM fin_account_opening x WHERE x.account_id = p.id)
  AND NOT EXISTS (SELECT 1 FROM fin_account_rule x WHERE x.account_id = p.id)
  AND NOT EXISTS (SELECT 1 FROM fin_budget x WHERE x.account_id = p.id)
  AND NOT EXISTS (SELECT 1 FROM fin_cash_account x WHERE x.account_id = p.id)
  AND NOT EXISTS (SELECT 1 FROM fin_io_category x WHERE x.account_id = p.id)
  AND NOT EXISTS (SELECT 1 FROM fin_io_doc x WHERE x.account_id = p.id)
  AND NOT EXISTS (SELECT 1 FROM fin_bill x WHERE x.expense_account_id = p.id)
  AND NOT EXISTS (SELECT 1 FROM fin_settlement x WHERE x.account_id = p.id)
  AND NOT EXISTS (SELECT 1 FROM fin_offset x WHERE x.account_id = p.id)
  AND NOT EXISTS (SELECT 1 FROM fin_advance x WHERE x.account_id = p.id)
  AND NOT EXISTS (SELECT 1 FROM fin_consumable_use x WHERE x.expense_account_id = p.id)
  AND NOT EXISTS (SELECT 1 FROM fin_note_log x WHERE x.account_id = p.id)
  AND NOT EXISTS (SELECT 1 FROM fin_fund_transfer x WHERE x.from_account_id = p.id OR x.to_account_id = p.id)
  AND NOT EXISTS (SELECT 1 FROM fin_bank_statement x WHERE x.account_id = p.id)
  AND NOT EXISTS (SELECT 1 FROM fin_expense_claim x WHERE x.pay_account_id = p.id)
  AND NOT EXISTS (SELECT 1 FROM fin_expense_claim_item x WHERE x.account_id = p.id)
  AND NOT EXISTS (SELECT 1 FROM fin_loan x WHERE x.pay_account_id = p.id)
  AND NOT EXISTS (SELECT 1 FROM fin_loan_repay x WHERE x.account_id = p.id)
  AND NOT EXISTS (SELECT 1 FROM fin_asset x WHERE x.expense_account_id = p.id)
  AND NOT EXISTS (SELECT 1 FROM scm_trade_doc x WHERE x.freight_account_id = p.id)
  AND NOT EXISTS (SELECT 1 FROM scm_trade_draft x WHERE x.freight_account_id = p.id)
  AND NOT EXISTS (SELECT 1 FROM wms_stock_doc x WHERE x.fee_account_id = p.id);

INSERT INTO fin_account (tenant_id, code, name, parent_id, category, direction, status, create_time, update_time)
SELECT p.tenant_id, g.code, g.name, p.id, p.category, p.direction, 1, NOW(), NOW()
FROM tmp_turnover_parent p
JOIN (SELECT '141101' AS code, '包装物' AS name UNION ALL SELECT '141102', '低值易耗品') g
WHERE NOT EXISTS (SELECT 1 FROM fin_account x WHERE x.tenant_id = p.tenant_id AND x.code = g.code);

DROP TABLE IF EXISTS tmp_turnover_parent;

-- ---------------------------------------------------- 2. 物料分类「包装物」

DROP TABLE IF EXISTS tmp_package_tenant;
CREATE TABLE tmp_package_tenant AS
SELECT t.id AS tenant_id,
       COALESCE((SELECT MAX(c.sort) FROM wms_material_category c WHERE c.tenant_id = t.id AND c.parent_id = 0), 0) + 1 AS sort
FROM (SELECT id FROM sys_tenant UNION SELECT 1) t
WHERE NOT EXISTS (SELECT 1 FROM wms_material_category c WHERE c.tenant_id = t.id AND c.code = 'PACKAGE')
  AND NOT EXISTS (SELECT 1 FROM wms_material_category c WHERE c.tenant_id = t.id AND c.parent_id = 0 AND c.name = '包装物');

INSERT INTO wms_material_category (tenant_id, parent_id, ancestors, code, name, sort, status, builtin, create_time, update_time)
SELECT t.tenant_id, 0, '0', 'PACKAGE', '包装物', t.sort, 1, 1, NOW(), NOW()
FROM tmp_package_tenant t;

DROP TABLE IF EXISTS tmp_package_tenant;
