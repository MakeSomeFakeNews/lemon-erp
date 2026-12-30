-- 在 20261228_production_quality.sql 之后执行。存量检验单从版本 0 开始。
SET NAMES utf8mb4;
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_inspection' AND column_name = 'revision'),
    'SELECT 1', 'ALTER TABLE mes_inspection ADD COLUMN revision BIGINT NOT NULL DEFAULT 0 COMMENT ''检验单版本号'' AFTER inspect_serials');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

CREATE TABLE IF NOT EXISTS hr_payroll_month (
    id                 BIGINT   NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id          BIGINT   NOT NULL DEFAULT 1 COMMENT '租户ID',
    period             INT      NOT NULL COMMENT '工资月份 yyyyMM',
    attendance_changed TINYINT  NOT NULL DEFAULT 0 COMMENT '工资生成后考勤或假勤已变动',
    create_time        DATETIME          DEFAULT NULL COMMENT '创建时间',
    update_time        DATETIME          DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_payroll_month (period, tenant_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '工资月份互斥和考勤变动标记';

-- 旧版生成的工资草稿没有月份记录，无法确认生成后考勤、假勤是否变动，标记为需要重新生成后才能确认。
-- 新版生成工资表时一定先建立月份记录，重跑不会再次作废已重新生成的草稿。
INSERT INTO hr_payroll_month (tenant_id, period, attendance_changed, create_time, update_time)
SELECT p.tenant_id, p.period, 1, NOW(), NOW() FROM hr_payroll p
WHERE p.status IN ('DRAFT', 'APPROVING')
  AND NOT EXISTS (SELECT 1 FROM hr_payroll_month m WHERE m.tenant_id = p.tenant_id AND m.period = p.period);

-- 先进先出的结存批次记录来源工单，同日的外购、其他工单不再混淆。已有批次保留为空，核算时按完工日期匹配。
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'fin_cost_layer' AND column_name = 'wo_id'),
    'SELECT 1', 'ALTER TABLE fin_cost_layer ADD COLUMN wo_id BIGINT DEFAULT NULL COMMENT ''来源的完工工单，0 为其他来源，空为升级前结转、没有记录来源'' AFTER amount');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'fin_cost_layer' AND column_name = 'order_id'),
    'SELECT 1', 'ALTER TABLE fin_cost_layer ADD COLUMN order_id BIGINT DEFAULT NULL COMMENT ''来源的采购订单，采购退货优先冲减'' AFTER wo_id');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'fin_cost_layer' AND column_name = 'order_item_id'),
    'SELECT 1', 'ALTER TABLE fin_cost_layer ADD COLUMN order_item_id BIGINT DEFAULT NULL COMMENT ''来源的采购订单行，采购退货优先冲减同一行的批次'' AFTER order_id');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 工单各物料的净领料和在产品余额逐期结转，跨期退料按实际金额冲减。升级前核算的期间没有结转，核算时按数量和单价还原。
CREATE TABLE IF NOT EXISTS fin_wo_material_cost (
    id            BIGINT         NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id     BIGINT         NOT NULL DEFAULT 1 COMMENT '租户ID',
    period        INT            NOT NULL COMMENT '会计期间',
    wo_id         BIGINT         NOT NULL COMMENT '生产工单',
    material_id   BIGINT         NOT NULL COMMENT '领用物料',
    issued_qty    DECIMAL(18, 4) NOT NULL DEFAULT 0 COMMENT '截至期末的净领料数量',
    issued_amount DECIMAL(18, 2) NOT NULL DEFAULT 0 COMMENT '截至期末的净领料金额',
    wip_qty       DECIMAL(18, 4) NOT NULL DEFAULT 0 COMMENT '其中仍在在产品中的数量',
    wip_amount    DECIMAL(18, 2) NOT NULL DEFAULT 0 COMMENT '其中仍在在产品中的金额',
    create_time   DATETIME       DEFAULT NULL COMMENT '创建时间',
    update_time   DATETIME       DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_wo_material_cost (wo_id, material_id, period, tenant_id),
    KEY idx_wo_material_period (period, tenant_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '工单各物料的累计净领料和在产品余额：以后期间退料按实际金额冲减';

-- 来料判定报废后，库存转为待报废并保持冻结，报废出库时解冻。
INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, tag_color, sort, status, builtin, create_time, update_time)
SELECT 'wms_hold_status', '待报废', 'SCRAPPING', 'volcano', 5, 1, 1, NOW(), NOW()
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'wms_hold_status' AND dict_value = 'SCRAPPING');

ALTER TABLE wms_stock_hold MODIFY COLUMN status VARCHAR(16) NOT NULL COMMENT '状态(字典 wms_hold_status) PENDING待检 REJECTED不合格 SCRAPPING待报废 RELEASED已放行 RETURNED已退货';

-- 冻结行保存仍冻结的序列号。旧记录为空，按入库单的序列号流水推断，首次部分退货时写入。
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'wms_stock_hold' AND column_name = 'serial_nos'),
    'SELECT 1', 'ALTER TABLE wms_stock_hold ADD COLUMN serial_nos TEXT COMMENT ''仍冻结的序列号，逗号分隔：来料，或与来料冻结重叠的出货判退'' AFTER insp_no');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'wms_stock_hold' AND column_name = 'covered'),
    'SELECT 1', 'ALTER TABLE wms_stock_hold ADD COLUMN covered TINYINT NOT NULL DEFAULT 0 COMMENT ''1 为同一实物已由来料冻结占用冻结数，本行不重复计入库存冻结数'' AFTER serial_nos');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 报废出库单解除的冻结，冲销时据此恢复待报废。
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'wms_stock_hold' AND column_name = 'scrap_doc_id'),
    'SELECT 1', 'ALTER TABLE wms_stock_hold ADD COLUMN scrap_doc_id BIGINT DEFAULT NULL COMMENT ''解除待报废冻结的报废出库单'' AFTER covered');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 手工放行的数量，之后判定报废时据此重新冻结。
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'wms_stock_hold' AND column_name = 'release_qty'),
    'SELECT 1', 'ALTER TABLE wms_stock_hold ADD COLUMN release_qty DECIMAL(18, 4) DEFAULT NULL COMMENT ''放行时的数量，重新冻结后减少，升级前放行的为空'' AFTER remark');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'wms_stock_hold' AND index_name = 'idx_hold_scrap_doc'),
    'SELECT 1', 'ALTER TABLE wms_stock_hold ADD KEY idx_hold_scrap_doc (scrap_doc_id)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 报废出库单对应的处理单，未确认的草稿按备注回填。
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'wms_stock_doc' AND column_name = 'hold_source_no'),
    'SELECT 1', 'ALTER TABLE wms_stock_doc ADD COLUMN hold_source_no VARCHAR(32) DEFAULT NULL COMMENT ''不合格品处理单生成的报废出库单：处理单号，确认时只解除该处理单的待报废冻结'' AFTER source_no');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
UPDATE wms_stock_doc SET hold_source_no = (SELECT MAX(n.ncr_no) FROM qms_ncr n WHERE n.tenant_id = wms_stock_doc.tenant_id
                                          AND wms_stock_doc.remark = CONCAT('不合格品报废 ', n.ncr_no))
WHERE kind = 'OUT' AND biz_type = 'SCRAP' AND status IN ('DRAFT', 'APPROVING') AND hold_source_no IS NULL AND remark LIKE '不合格品报废 %';

-- 调拨的舍入误差，分几张单调出时结转，只记录升级后的流水。
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'wms_stock_flow' AND column_name = 'cost_rounding'),
    'SELECT 1', 'ALTER TABLE wms_stock_flow ADD COLUMN cost_rounding DECIMAL(20, 8) DEFAULT NULL COMMENT ''调拨的舍入误差：成本金额 − 数量 × 未舍入的均价，其他业务、升级前的流水为空'' AFTER create_time');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 同仓跨库位的验收和退回都会产生本仓正向流水，后续按实际退回、损耗的分摊金额汇总。
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'wms_transfer_diff' AND column_name = 'back_cost'),
    'SELECT 1', 'ALTER TABLE wms_transfer_diff ADD COLUMN back_cost DECIMAL(18, 2) DEFAULT NULL COMMENT ''在途退回或损耗实际冲回的成本金额'' AFTER ref_doc_id');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 来料挑选只放行属于挑选的冻结。
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'qms_ncr_line' AND column_name = 'held_qty'),
    'SELECT 1', 'ALTER TABLE qms_ncr_line ADD COLUMN held_qty DECIMAL(18, 4) DEFAULT NULL COMMENT ''来料待挑选时属于本行的冻结数量，录入结果时放行不超过它，升级前评审的为空'' AFTER good_qty');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 每项最多 200 个实测值，每个最多 12 位整数、6 位小数，逗号分隔。
ALTER TABLE qms_inspection_item MODIFY COLUMN measured VARCHAR(4500) DEFAULT NULL COMMENT '定量项目的实测值，逗号分隔';

-- 历史报告保留。按期间保留已有报告的检查，新自动报告通过唯一键认领。
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'ai_report' AND column_name = 'auto_slot'),
    'SELECT 1', 'ALTER TABLE ai_report ADD COLUMN auto_slot TINYINT DEFAULT NULL COMMENT ''有效自动报告取 1，手工或失败报告为空'' AFTER user_id');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'ai_report' AND index_name = 'uk_ai_report_auto'),
    'SELECT 1', 'ALTER TABLE ai_report ADD UNIQUE KEY uk_ai_report_auto (tenant_id, period_type, period_start, auto_slot)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'qms_inspection_plan' AND column_name = 'revision'),
    'SELECT 1', 'ALTER TABLE qms_inspection_plan ADD COLUMN revision BIGINT NOT NULL DEFAULT 0 COMMENT ''检验方案规则版本号'' AFTER status');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_inspection' AND column_name = 'plan_revision'),
    'SELECT 1', 'ALTER TABLE mes_inspection ADD COLUMN plan_revision BIGINT DEFAULT NULL COMMENT ''送检时的检验方案规则版本号'' AFTER plan_id');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

CREATE TABLE IF NOT EXISTS fin_book_control (
    id          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id   BIGINT      NOT NULL DEFAULT 1 COMMENT '租户ID',
    kind        VARCHAR(16) NOT NULL COMMENT '业务类型 CLOSE结账顺序 COST成本核算',
    revision    BIGINT      NOT NULL DEFAULT 0 COMMENT '业务数据版本号',
    create_time DATETIME             DEFAULT NULL COMMENT '创建时间',
    update_time DATETIME             DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_fin_book_control (kind, tenant_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '账套结账互斥及成本核算版本';

-- 预置稳定的账套互斥行，重复执行不改变已累计的版本。
INSERT INTO fin_book_control (tenant_id, kind, revision, create_time, update_time)
SELECT t.id, 'CLOSE', 0, NOW(), NOW() FROM sys_tenant t
WHERE NOT EXISTS (SELECT 1 FROM fin_book_control c WHERE c.tenant_id = t.id AND c.kind = 'CLOSE');

INSERT INTO fin_book_control (tenant_id, kind, revision, create_time, update_time)
SELECT t.id, 'COST', 0, NOW(), NOW() FROM sys_tenant t
WHERE NOT EXISTS (SELECT 1 FROM fin_book_control c WHERE c.tenant_id = t.id AND c.kind = 'COST');

-- 重新计价的履约基准及草稿报价。保留历史订单币种优惠，由应用按原汇率换算。
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'scm_order_item' AND column_name = 'pricing_base_qty'),
    'SELECT 1', 'ALTER TABLE scm_order_item ADD COLUMN pricing_base_qty DECIMAL(18, 4) DEFAULT -1 COMMENT ''最近一次重新计价时已履约的数量'' AFTER done_amount');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'scm_order_item' AND column_name = 'pricing_base_amount'),
    'SELECT 1', 'ALTER TABLE scm_order_item ADD COLUMN pricing_base_amount DECIMAL(18, 2) DEFAULT NULL COMMENT ''最近一次重新计价时已履约的金额（订单币种）'' AFTER pricing_base_qty');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'scm_trade_draft' AND column_name = 'order_discount_base'),
    'SELECT 1', 'ALTER TABLE scm_trade_draft ADD COLUMN order_discount_base DECIMAL(18, 2) DEFAULT NULL COMMENT ''采购入库手工指定的本单优惠（含税，本位币）'' AFTER order_discount');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'scm_trade_draft' AND column_name = 'revision'),
    'SELECT 1', 'ALTER TABLE scm_trade_draft ADD COLUMN revision BIGINT NOT NULL DEFAULT 0 COMMENT ''草稿修订号'' AFTER order_discount_base');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 仅加列时已有的数据需要回填，且只回填有过影响金额的变更（改数量、单价、整单优惠，增删行）的行，只改交期的、变更时新增后没有再改过价的行沿用原计价规则。
-- 履约数非负，临时默认值 -1 标记尚未处理的旧行，中断后可继续。
-- 列的最终默认值为空。重跑时不能改写上线后仅调整交期、未改价且基准为空的订单行。
UPDATE scm_order_item
SET pricing_base_qty = GREATEST(done_qty - replenish_qty, 0), pricing_base_amount = done_amount
WHERE pricing_base_qty = -1
  AND EXISTS (
    SELECT 1 FROM scm_order_change c
    WHERE c.tenant_id = scm_order_item.tenant_id AND c.order_id = scm_order_item.order_id AND c.status = 'APPROVED'
      AND c.id > COALESCE((SELECT MAX(a.change_id) FROM scm_order_change_item a WHERE a.tenant_id = scm_order_item.tenant_id
                           AND a.order_item_id = scm_order_item.id AND a.action = 'ADD'), 0)
      AND (EXISTS (SELECT 1 FROM scm_order_change_item x WHERE x.tenant_id = c.tenant_id AND x.change_id = c.id
                   AND x.order_item_id = scm_order_item.id AND x.action = 'MODIFY' AND (x.new_qty <> x.old_qty OR x.new_price <> x.old_price))
        OR ((COALESCE(c.old_whole_discount, 0) <> 0 OR COALESCE(c.new_whole_discount, 0) <> 0 OR scm_order_item.discount_share <> 0)
            AND (COALESCE(c.old_whole_discount, 0) <> COALESCE(c.new_whole_discount, 0)
              OR EXISTS (SELECT 1 FROM scm_order_change_item x WHERE x.tenant_id = c.tenant_id AND x.change_id = c.id
                         AND (x.action <> 'MODIFY' OR x.new_qty <> x.old_qty OR x.new_price <> x.old_price))))));
UPDATE scm_order_item SET pricing_base_qty = NULL WHERE pricing_base_qty = -1;
-- 早期开发版按订单版本回填，只改过交期的行也被当作重新计价。应用只在影响金额的变更生效时写入基准，没有这种变更的一律清除。
UPDATE scm_order_item SET pricing_base_qty = NULL, pricing_base_amount = NULL
WHERE (pricing_base_qty IS NOT NULL OR pricing_base_amount IS NOT NULL)
  AND NOT EXISTS (
    SELECT 1 FROM scm_order_change c
    WHERE c.tenant_id = scm_order_item.tenant_id AND c.order_id = scm_order_item.order_id AND c.status = 'APPROVED'
      AND c.id > COALESCE((SELECT MAX(a.change_id) FROM scm_order_change_item a WHERE a.tenant_id = scm_order_item.tenant_id
                           AND a.order_item_id = scm_order_item.id AND a.action = 'ADD'), 0)
      AND (EXISTS (SELECT 1 FROM scm_order_change_item x WHERE x.tenant_id = c.tenant_id AND x.change_id = c.id
                   AND x.order_item_id = scm_order_item.id AND x.action = 'MODIFY' AND (x.new_qty <> x.old_qty OR x.new_price <> x.old_price))
        OR ((COALESCE(c.old_whole_discount, 0) <> 0 OR COALESCE(c.new_whole_discount, 0) <> 0 OR scm_order_item.discount_share <> 0)
            AND (COALESCE(c.old_whole_discount, 0) <> COALESCE(c.new_whole_discount, 0)
              OR EXISTS (SELECT 1 FROM scm_order_change_item x WHERE x.tenant_id = c.tenant_id AND x.change_id = c.id
                         AND (x.action <> 'MODIFY' OR x.new_qty <> x.old_qty OR x.new_price <> x.old_price))))));
-- 最后一次影响金额的变更早于首次出入库的，生效时还没有履约，基准为 0（与新建订单一致），已按升级时的履约回填的一并更正。
UPDATE scm_order_item SET pricing_base_qty = 0, pricing_base_amount = 0
WHERE pricing_base_qty > 0
  AND (
    SELECT MAX(c.approve_time) FROM scm_order_change c
    WHERE c.tenant_id = scm_order_item.tenant_id AND c.order_id = scm_order_item.order_id AND c.status = 'APPROVED'
      AND c.id > COALESCE((SELECT MAX(a.change_id) FROM scm_order_change_item a WHERE a.tenant_id = scm_order_item.tenant_id
                           AND a.order_item_id = scm_order_item.id AND a.action = 'ADD'), 0)
      AND (EXISTS (SELECT 1 FROM scm_order_change_item x WHERE x.tenant_id = c.tenant_id AND x.change_id = c.id
                   AND x.order_item_id = scm_order_item.id AND x.action = 'MODIFY' AND (x.new_qty <> x.old_qty OR x.new_price <> x.old_price))
        OR ((COALESCE(c.old_whole_discount, 0) <> 0 OR COALESCE(c.new_whole_discount, 0) <> 0 OR scm_order_item.discount_share <> 0)
            AND (COALESCE(c.old_whole_discount, 0) <> COALESCE(c.new_whole_discount, 0)
              OR EXISTS (SELECT 1 FROM scm_order_change_item x WHERE x.tenant_id = c.tenant_id AND x.change_id = c.id
                         AND (x.action <> 'MODIFY' OR x.new_qty <> x.old_qty OR x.new_price <> x.old_price)))))) < (
    SELECT MIN(COALESCE(d.post_time, d.create_time)) FROM scm_trade_doc d
    JOIN scm_trade_doc_item t ON t.tenant_id = d.tenant_id AND t.doc_id = d.id
    WHERE t.tenant_id = scm_order_item.tenant_id AND t.order_item_id = scm_order_item.id);
ALTER TABLE scm_order_item ALTER COLUMN pricing_base_qty SET DEFAULT NULL;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'scm_order_item' AND column_name = 'replenish_open_qty'),
    'SELECT 1', 'ALTER TABLE scm_order_item ADD COLUMN replenish_open_qty DECIMAL(18, 4) NOT NULL DEFAULT -1 COMMENT ''其中尚未补回的数量'' AFTER replenish_qty');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'scm_order_item' AND column_name = 'replenish_open_amount'),
    'SELECT 1', 'ALTER TABLE scm_order_item ADD COLUMN replenish_open_amount DECIMAL(18, 2) DEFAULT 0 COMMENT ''尚未补回部分退货时冲减的金额（订单币种），升级前退货的为空'' AFTER replenish_open_qty');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'scm_order_item' AND column_name = 'replenish_open_share'),
    'SELECT 1', 'ALTER TABLE scm_order_item ADD COLUMN replenish_open_share DECIMAL(18, 2) DEFAULT 0 COMMENT ''尚未补回部分退货时冲减的整单优惠（订单币种），升级前退货的为空'' AFTER replenish_open_amount');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 补收、补发的退货按出入库顺序抵扣之后的出入库，算出还没有补回的数量。临时默认值 -1 标记尚未处理的旧行。
-- 旧版没有记录退货时冲减的金额，未补回的金额先留空，后面按退货单还原；已补回的不再影响后续计价。
DROP TEMPORARY TABLE IF EXISTS lemon_replenish_open;
CREATE TEMPORARY TABLE lemon_replenish_open AS
SELECT w.tenant_id, w.id, MAX(CASE WHEN w.seq = 1 THEN w.balance END) - LEAST(MIN(w.balance), 0) AS open_qty
FROM (
    SELECT i.tenant_id, i.id,
           SUM(CASE WHEN d.kind IN ('PURCHASE_IN', 'SALES_OUT') THEN -t.qty WHEN d.replenish = 1 THEN t.qty ELSE 0 END)
               OVER (PARTITION BY i.tenant_id, i.id ORDER BY d.id, t.id) AS balance,
           ROW_NUMBER() OVER (PARTITION BY i.tenant_id, i.id ORDER BY d.id DESC, t.id DESC) AS seq
    FROM scm_order_item i
    JOIN scm_trade_doc_item t ON t.tenant_id = i.tenant_id AND t.order_item_id = i.id
    JOIN scm_trade_doc d ON d.tenant_id = i.tenant_id AND d.id = t.doc_id
    WHERE i.replenish_open_qty = -1 AND i.replenish_qty > 0
) w
GROUP BY w.tenant_id, w.id;
UPDATE scm_order_item i
JOIN lemon_replenish_open r ON r.tenant_id = i.tenant_id AND r.id = i.id
SET i.replenish_open_qty = r.open_qty, i.replenish_open_amount = NULL, i.replenish_open_share = NULL
WHERE i.replenish_open_qty = -1 AND r.open_qty > 0;
UPDATE scm_order_item SET replenish_open_qty = 0 WHERE replenish_open_qty = -1;
ALTER TABLE scm_order_item ALTER COLUMN replenish_open_qty SET DEFAULT 0;
DROP TEMPORARY TABLE IF EXISTS lemon_replenish_open;

-- 编辑版本独立于规则版本，改名和排序不影响旧检验单。
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'qms_inspection_plan' AND column_name = 'edit_revision'),
    'SELECT 1', 'ALTER TABLE qms_inspection_plan ADD COLUMN edit_revision BIGINT NOT NULL DEFAULT 0 COMMENT ''检验方案编辑版本号'' AFTER revision');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 审核时逐行核对报价。历史草稿没有保存行报价，保留空值。
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'scm_trade_draft_item' AND column_name = 'quoted_amount'),
    'SELECT 1', 'ALTER TABLE scm_trade_draft_item ADD COLUMN quoted_amount DECIMAL(18, 2) DEFAULT NULL COMMENT ''引用订单时本行含税成交报价（本位币）'' AFTER price');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 分开记录已退款优惠、订单币余额与报价分摊额，保留项目领料暂估及结转金额。
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'scm_order_item' AND column_name = 'return_share'),
    'SELECT 1', 'ALTER TABLE scm_order_item ADD COLUMN return_share DECIMAL(18, 2) NOT NULL DEFAULT 0 COMMENT ''已退款不补发的合同优惠（订单币种）'' AFTER return_amount');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'scm_trade_doc_item' AND column_name = 'amount_fc'),
    'SELECT 1', 'ALTER TABLE scm_trade_doc_item ADD COLUMN amount_fc DECIMAL(18, 2) DEFAULT NULL COMMENT ''成交净额（订单币种）'' AFTER amount');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'scm_trade_doc_item' AND column_name = 'discount_share_fc'),
    'SELECT 1', 'ALTER TABLE scm_trade_doc_item ADD COLUMN discount_share_fc DECIMAL(18, 2) DEFAULT NULL COMMENT ''实际分摊优惠（订单币种）'' AFTER discount_share');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 重新计价发生在哪张出入库单之后。
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'scm_order_item' AND column_name = 'pricing_base_doc_id'),
    'SELECT 1', 'ALTER TABLE scm_order_item ADD COLUMN pricing_base_doc_id BIGINT DEFAULT NULL COMMENT ''最近一次重新计价时订单最后一张出入库单，升级前改价的为空'' AFTER pricing_base_amount');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 订单变更由哪一版生效：加列时已有的为 0，之后由应用写 1。应用已经正确处理待补回余额，重跑时不再判断。
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'scm_order_change' AND column_name = 'replenish_tracked'),
    'SELECT 1', 'ALTER TABLE scm_order_change ADD COLUMN replenish_tracked TINYINT NOT NULL DEFAULT 0 COMMENT ''1 生效时已处理待补回余额 0 旧版生效'' AFTER approve_time');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
ALTER TABLE scm_order_change ALTER COLUMN replenish_tracked SET DEFAULT 1;

-- 退货之后本行重新计价的，待补回的数量已按新价并入未履约部分，不再恢复原金额，只保留重新计价之后的退货。已执行过本脚本早期版本、
-- 金额已经填写的行一并更正。改数量、单价的变更（OWN）总是如此；整单优惠变更或其他行变更引起的（ANY），旧版同样并入，
-- 新版保留待补回金额，不能清除。只判断 replenish_tracked = 0 的变更（旧版，或加列之前的开发版生效）：之后还有旧版出入库的
-- （旧版的出入库没有原币成交金额），或之前没有新版出入库、且计价基准不大于变更前履约数量的，是旧版变更；
-- 之前已有新版出入库、基准不大于变更前履约的，可能是本行不参与重新计价，不能确定（change_unknown），不更正，列入清单核对。
-- 只改交期等不影响金额的变更不处理。退货与变更在同一秒的不更正；其中旧版退货不能判断先后（order_unknown = 2），列入清单核对。
DROP TEMPORARY TABLE IF EXISTS lemon_replenish_event;
CREATE TEMPORARY TABLE lemon_replenish_event AS
SELECT e.tenant_id, e.id, e.scope, MAX(e.changed_at) AS changed_at
FROM (
    SELECT i.tenant_id, i.id, 'OWN' AS scope, c.approve_time AS changed_at
    FROM scm_order_item i
    JOIN scm_order_change_item x ON x.tenant_id = i.tenant_id AND x.order_item_id = i.id AND x.action = 'MODIFY'
         AND (x.new_qty <> x.old_qty OR x.new_price <> x.old_price)
    JOIN scm_order_change c ON c.tenant_id = x.tenant_id AND c.id = x.change_id AND c.status = 'APPROVED'
         AND c.replenish_tracked = 0
    WHERE i.replenish_open_qty > 0
    UNION ALL
    SELECT i.tenant_id, i.id, 'ANY' AS scope, c.approve_time AS changed_at
    FROM scm_order_item i
    JOIN scm_order_change c ON c.tenant_id = i.tenant_id AND c.order_id = i.order_id AND c.status = 'APPROVED'
         AND c.replenish_tracked = 0
    WHERE i.replenish_open_qty > 0
      AND c.id > COALESCE((SELECT MAX(a.change_id) FROM scm_order_change_item a WHERE a.tenant_id = i.tenant_id
                           AND a.order_item_id = i.id AND a.action = 'ADD'), 0)
      AND (COALESCE(c.old_whole_discount, 0) <> 0 OR COALESCE(c.new_whole_discount, 0) <> 0 OR i.discount_share <> 0)
      AND (COALESCE(c.old_whole_discount, 0) <> COALESCE(c.new_whole_discount, 0)
        OR EXISTS (SELECT 1 FROM scm_order_change_item x WHERE x.tenant_id = c.tenant_id AND x.change_id = c.id
                   AND (x.action <> 'MODIFY' OR x.new_qty <> x.old_qty OR x.new_price <> x.old_price)))
) e
WHERE e.changed_at IS NOT NULL
GROUP BY e.tenant_id, e.id, e.scope;
DROP TEMPORARY TABLE IF EXISTS lemon_replenish_reprice;
CREATE TEMPORARY TABLE lemon_replenish_reprice AS
SELECT g.tenant_id, g.id, MIN(CASE WHEN g.merged = 1 THEN g.open_after END) AS open_after,
       MAX(CASE WHEN g.merged = 1 THEN g.order_unknown ELSE 0 END) AS order_unknown, MAX(CASE WHEN g.merged = 2 THEN 1 ELSE 0 END) AS change_unknown
FROM (
    SELECT q.*, CASE WHEN q.scope = 'OWN' OR q.legacy_after = 1 THEN 1 WHEN q.base_qty > q.qty_before THEN 0
                     WHEN q.current_before = 1 THEN 2 ELSE 1 END AS merged
    FROM (
    SELECT w.tenant_id, w.id, w.scope, MAX(w.base_qty) AS base_qty,
           -SUM(CASE WHEN w.later = 0 THEN w.delta ELSE 0 END) AS qty_before,
           MAX(CASE WHEN w.later = 1 AND w.legacy = 1 THEN 1 ELSE 0 END) AS legacy_after,
           MAX(CASE WHEN w.later = 0 AND w.legacy = 0 THEN 1 ELSE 0 END) AS current_before,
           COALESCE(MAX(CASE WHEN w.later = 1 AND w.seq = 1 THEN w.balance END) - LEAST(MIN(CASE WHEN w.later = 1 THEN w.balance END), 0), 0) AS open_after,
           MAX(CASE WHEN w.delta > 0 AND w.posted_at = w.changed_at THEN 1 + w.legacy ELSE 0 END) AS order_unknown
    FROM (
        SELECT p.*, SUM(p.delta) OVER (PARTITION BY p.tenant_id, p.id, p.scope, p.later ORDER BY p.doc_id, p.line_id) AS balance,
               ROW_NUMBER() OVER (PARTITION BY p.tenant_id, p.id, p.scope, p.later ORDER BY p.doc_id DESC, p.line_id DESC) AS seq
        FROM (
            SELECT e.tenant_id, e.id, e.scope, e.changed_at, COALESCE(i.pricing_base_qty, -1) AS base_qty, d.id AS doc_id, t.id AS line_id,
                   COALESCE(d.post_time, d.create_time) AS posted_at, CASE WHEN t.amount_fc IS NULL THEN 1 ELSE 0 END AS legacy,
                   CASE WHEN COALESCE(d.post_time, d.create_time) > e.changed_at THEN 1 ELSE 0 END AS later,
                   CASE WHEN d.kind IN ('PURCHASE_IN', 'SALES_OUT') THEN -t.qty WHEN d.replenish = 1 THEN t.qty ELSE 0 END AS delta
            FROM lemon_replenish_event e
            JOIN scm_order_item i ON i.tenant_id = e.tenant_id AND i.id = e.id
            JOIN scm_trade_doc_item t ON t.tenant_id = e.tenant_id AND t.order_item_id = e.id
            JOIN scm_trade_doc d ON d.tenant_id = t.tenant_id AND d.id = t.doc_id
        ) p
    ) w
    GROUP BY w.tenant_id, w.id, w.scope
    ) q
) g
GROUP BY g.tenant_id, g.id;
UPDATE scm_order_item i
JOIN lemon_replenish_reprice r ON r.tenant_id = i.tenant_id AND r.id = i.id
SET i.replenish_open_amount = CASE WHEN r.open_after = 0 THEN 0 END, i.replenish_open_share = CASE WHEN r.open_after = 0 THEN 0 END,
    i.replenish_open_qty = r.open_after
WHERE r.order_unknown = 0 AND r.open_after < i.replenish_open_qty;
DROP TEMPORARY TABLE IF EXISTS lemon_replenish_event;

-- 还没有补回的退货按原退货单的实际冲减金额还原：先退的先补回，剩下的是最近几次退货。原币金额取明细，没有的取单行单据的原币合计，
-- 或由本位币按汇率反算；有多种可能的保留为空，列入清单核对。冲减的整单优惠没有单独记录，按剩余的已消耗优惠和数量推算。
-- 已执行过本脚本早期版本、金额仍为空的行一并处理。
DROP TEMPORARY TABLE IF EXISTS lemon_replenish_amount;
CREATE TEMPORARY TABLE lemon_replenish_amount AS
SELECT x.tenant_id, x.id,
       CASE WHEN COUNT(x.fc) = COUNT(*) AND SUM(x.take_qty) = MAX(x.open_qty)
            THEN SUM(CASE WHEN x.take_qty = x.qty THEN x.fc ELSE ROUND(x.fc * x.take_qty / x.qty, 2) END) END AS open_amount,
       MAX(CASE WHEN x.amount_fc IS NULL THEN 1 ELSE 0 END) AS legacy
FROM (
    SELECT r.*, LEAST(r.qty, r.open_qty - r.later_qty) AS take_qty,
           CASE WHEN r.amount_fc IS NOT NULL THEN r.amount_fc
                WHEN r.exchange_rate = 1 THEN r.amount
                WHEN r.line_count = 1 THEN r.doc_amount_fc
                WHEN r.exchange_rate > 0 AND ROUND((r.guess + 0.01) * r.exchange_rate, 2) <> r.amount
                     AND ROUND((r.guess - 0.01) * r.exchange_rate, 2) <> r.amount THEN r.guess END AS fc
    FROM (
        SELECT i.tenant_id, i.id, i.replenish_open_qty AS open_qty, t.qty, t.amount, t.amount_fc, d.amount_fc AS doc_amount_fc, d.exchange_rate,
               ROUND(t.amount / NULLIF(d.exchange_rate, 0), 2) AS guess,
               (SELECT COUNT(*) FROM scm_trade_doc_item n WHERE n.tenant_id = t.tenant_id AND n.doc_id = t.doc_id) AS line_count,
               SUM(t.qty) OVER (PARTITION BY i.tenant_id, i.id ORDER BY d.id DESC, t.id DESC) - t.qty AS later_qty
        FROM scm_order_item i
        JOIN scm_trade_doc_item t ON t.tenant_id = i.tenant_id AND t.order_item_id = i.id
        JOIN scm_trade_doc d ON d.tenant_id = i.tenant_id AND d.id = t.doc_id AND d.replenish = 1
             AND d.kind IN ('PURCHASE_RETURN', 'SALES_RETURN')
        WHERE i.replenish_open_qty > 0
          AND NOT EXISTS (SELECT 1 FROM lemon_replenish_reprice u WHERE u.tenant_id = i.tenant_id AND u.id = i.id AND u.order_unknown = 2)
    ) r
    WHERE r.later_qty < r.open_qty
) x
GROUP BY x.tenant_id, x.id;
UPDATE scm_order_item i
JOIN lemon_replenish_amount r ON r.tenant_id = i.tenant_id AND r.id = i.id
SET i.replenish_open_amount = r.open_amount,
    i.replenish_open_share = LEAST(GREATEST(i.discount_share - i.done_share, 0),
        CASE WHEN i.done_qty > i.replenish_qty THEN ROUND(i.done_share * i.replenish_open_qty / (i.done_qty - i.replenish_qty), 2)
             ELSE ROUND(i.discount_share * i.replenish_open_qty / GREATEST(i.qty, i.replenish_open_qty), 2) END)
WHERE i.replenish_open_amount IS NULL AND r.open_amount IS NOT NULL;
-- 旧版补收、补发按改价后的单价计价，部分补回的金额与退货时冲减的不同，按数量比例还原的余额就不再可靠。
-- 核对：行金额 − 已履约 − 待补回 应等于其余未履约数量 × 单价（超收为负）。不符且余额是按比例还原的（含早期脚本已填写的），
-- 或没有超收过、已履约加待补回已超过合同金额的，改为空（含升级后又有新版退货的），由应用按剩余合同金额计算，合计仍为合同金额；没有超收过、已履约金额已经达到合同金额的（settled），余额为 0。都列入清单核对。
DROP TEMPORARY TABLE IF EXISTS lemon_replenish_check;
CREATE TEMPORARY TABLE lemon_replenish_check AS
SELECT i.tenant_id, i.id, CASE WHEN i.done_amount >= i.amount AND p.max_qty <= i.qty THEN 1 ELSE 0 END AS settled,
       CASE WHEN ABS(i.replenish_open_amount - a.open_amount) <= 0.02
                 OR p.max_qty <= i.qty AND i.replenish_open_amount > 0 AND i.done_amount + i.replenish_open_amount > i.amount + 0.02 THEN 1 ELSE 0 END AS derived,
       CASE WHEN p.max_qty <= i.qty THEN 0 ELSE 1 END AS exceeded
FROM scm_order_item i
JOIN lemon_replenish_amount a ON a.tenant_id = i.tenant_id AND a.id = i.id AND a.legacy = 1
JOIN (
    SELECT q.tenant_id, q.id, COUNT(*) AS line_count, MAX(q.shipped) AS max_qty
    FROM (
        SELECT o.tenant_id, o.id, SUM(CASE WHEN d.kind IN ('PURCHASE_IN', 'SALES_OUT') THEN t.qty WHEN d.replenish = 1 THEN -t.qty ELSE 0 END)
                   OVER (PARTITION BY o.tenant_id, o.id ORDER BY d.id, t.id) AS shipped
        FROM scm_order_item o
        JOIN scm_trade_doc_item t ON t.tenant_id = o.tenant_id AND t.order_item_id = o.id
        JOIN scm_trade_doc d ON d.tenant_id = t.tenant_id AND d.id = t.doc_id
        WHERE o.replenish_open_qty > 0
    ) q
    GROUP BY q.tenant_id, q.id
) p ON p.tenant_id = i.tenant_id AND p.id = i.id
WHERE i.replenish_open_qty > 0 AND i.replenish_open_amount IS NOT NULL AND COALESCE(i.pricing_base_qty, 0) <= i.qty
  AND ABS(i.amount - i.done_amount - i.replenish_open_amount
          - (i.qty - i.done_qty + i.replenish_qty - i.replenish_open_qty) * i.price)
      > 0.01 * (p.line_count + 1) + 0.0001 * ABS(i.qty - i.done_qty + i.replenish_qty - i.replenish_open_qty);
UPDATE scm_order_item i
JOIN lemon_replenish_check r ON r.tenant_id = i.tenant_id AND r.id = i.id
SET i.replenish_open_amount = CASE WHEN r.settled = 1 THEN 0 END, i.replenish_open_share = CASE WHEN r.settled = 1 THEN 0 END
WHERE r.derived = 1;
DROP TEMPORARY TABLE IF EXISTS lemon_replenish_amount;
SELECT i.tenant_id, o.order_no, i.id AS order_item_id, i.amount, i.done_amount, i.replenish_open_qty,
       CASE WHEN r.order_unknown = 2 THEN 'REPLENISH_ORDER_UNKNOWN' WHEN r.change_unknown = 1 AND i.replenish_open_amount IS NOT NULL THEN 'REPLENISH_CHANGE_UNKNOWN'
            WHEN i.replenish_open_amount IS NOT NULL THEN 'REPLENISH_AMOUNT_EXCEEDED' ELSE 'REPLENISH_AMOUNT_UNKNOWN' END AS reason
FROM scm_order_item i
JOIN scm_order o ON o.tenant_id = i.tenant_id AND o.id = i.order_id
LEFT JOIN lemon_replenish_reprice r ON r.tenant_id = i.tenant_id AND r.id = i.id
LEFT JOIN lemon_replenish_check k ON k.tenant_id = i.tenant_id AND k.id = i.id
WHERE i.replenish_open_qty > 0 AND (i.replenish_open_amount IS NULL OR r.order_unknown = 2 OR r.change_unknown = 1
    OR (k.exceeded = 0 AND i.done_amount + i.replenish_open_amount > i.amount))
ORDER BY i.tenant_id, i.order_id, i.id;
DROP TEMPORARY TABLE IF EXISTS lemon_replenish_reprice;
DROP TEMPORARY TABLE IF EXISTS lemon_replenish_check;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'scm_trade_draft_item' AND column_name = 'quoted_discount_share'),
    'SELECT 1', 'ALTER TABLE scm_trade_draft_item ADD COLUMN quoted_discount_share DECIMAL(18, 2) DEFAULT NULL COMMENT ''报价分摊优惠（本位币）'' AFTER quoted_amount');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'pm_cost' AND column_name = 'estimated_amount'),
    'SELECT 1', 'ALTER TABLE pm_cost ADD COLUMN estimated_amount DECIMAL(18, 2) DEFAULT NULL COMMENT ''项目领料核算前暂估金额'' AFTER amount');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'pm_revenue' AND column_name = 'issue_cost'),
    'SELECT 1', 'ALTER TABLE pm_revenue ADD COLUMN issue_cost DECIMAL(18, 2) DEFAULT NULL COMMENT ''本次结转的项目领料成本'' AFTER expense_cost');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'pm_cost' AND index_name = 'idx_pm_issue'),
    'SELECT 1', 'ALTER TABLE pm_cost ADD KEY idx_pm_issue (source_no, source, tenant_id)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 仅记录升级后的计划数量变动，历史无明细时沿用原计划数量。
CREATE TABLE IF NOT EXISTS mes_wo_qty_change (
    id          BIGINT         NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id   BIGINT         NOT NULL DEFAULT 1 COMMENT '租户ID',
    wo_id       BIGINT         NOT NULL COMMENT '工单ID',
    change_date DATE           NOT NULL COMMENT '改量生效日期',
    before_qty  DECIMAL(18, 4) NOT NULL COMMENT '变更前计划生产数量',
    after_qty   DECIMAL(18, 4) NOT NULL COMMENT '变更后计划生产数量',
    PRIMARY KEY (id),
    KEY idx_wo_qty_date (wo_id, change_date, id, tenant_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '工单计划数量变更历史';

-- 实际关单金额、原币行折扣及检验单兼容标记。退款优惠核对状态仅在首次加列时将存量行标为 0。
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'scm_order_item' AND column_name = 'close_adjust_base'),
    'SELECT 1', 'ALTER TABLE scm_order_item ADD COLUMN close_adjust_base DECIMAL(18, 2) DEFAULT NULL COMMENT ''关单含税尾差（本位币）'' AFTER close_adjust');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'scm_trade_doc_item' AND column_name = 'line_discount_fc'),
    'SELECT 1', 'ALTER TABLE scm_trade_doc_item ADD COLUMN line_discount_fc DECIMAL(18, 2) DEFAULT NULL COMMENT ''行折扣额（订单币种）'' AFTER discount_amount');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_inspection' AND column_name = 'legacy_entry'),
    'SELECT 1', 'ALTER TABLE mes_inspection ADD COLUMN legacy_entry TINYINT NOT NULL DEFAULT 0 COMMENT ''旧版未传版本号的首次检验录入'' AFTER revision');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'scm_order_item' AND column_name = 'return_share_status'),
    'SELECT 1', 'ALTER TABLE scm_order_item ADD COLUMN return_share_status TINYINT NOT NULL DEFAULT 0 COMMENT ''退款优惠核对状态 1已核对 0升级中 -1待核对'' AFTER return_share');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

ALTER TABLE scm_order_item ALTER COLUMN return_share_status SET DEFAULT 1;

-- 变更前后都有出入库的，变更时的履约情况只能按时间推算。只读清单，基准仍等于升级时全部履约的须核对，见 sql/upgrade/README.md。
SELECT scm_order_item.tenant_id, o.order_no, scm_order_item.id AS order_item_id, scm_order_item.pricing_base_qty, scm_order_item.pricing_base_amount,
       (SELECT SUM(CASE WHEN d.kind IN ('PURCHASE_IN', 'SALES_OUT') THEN t.qty WHEN d.replenish = 1 THEN -t.qty ELSE 0 END)
        FROM scm_trade_doc d JOIN scm_trade_doc_item t ON t.tenant_id = d.tenant_id AND t.doc_id = d.id
        WHERE t.tenant_id = scm_order_item.tenant_id AND t.order_item_id = scm_order_item.id
          AND COALESCE(d.post_time, d.create_time) < (
    SELECT MAX(c.approve_time) FROM scm_order_change c
    WHERE c.tenant_id = scm_order_item.tenant_id AND c.order_id = scm_order_item.order_id AND c.status = 'APPROVED'
      AND c.id > COALESCE((SELECT MAX(a.change_id) FROM scm_order_change_item a WHERE a.tenant_id = scm_order_item.tenant_id
                           AND a.order_item_id = scm_order_item.id AND a.action = 'ADD'), 0)
      AND (EXISTS (SELECT 1 FROM scm_order_change_item x WHERE x.tenant_id = c.tenant_id AND x.change_id = c.id
                   AND x.order_item_id = scm_order_item.id AND x.action = 'MODIFY' AND (x.new_qty <> x.old_qty OR x.new_price <> x.old_price))
        OR ((COALESCE(c.old_whole_discount, 0) <> 0 OR COALESCE(c.new_whole_discount, 0) <> 0 OR scm_order_item.discount_share <> 0)
            AND (COALESCE(c.old_whole_discount, 0) <> COALESCE(c.new_whole_discount, 0)
              OR EXISTS (SELECT 1 FROM scm_order_change_item x WHERE x.tenant_id = c.tenant_id AND x.change_id = c.id
                         AND (x.action <> 'MODIFY' OR x.new_qty <> x.old_qty OR x.new_price <> x.old_price))))))) AS qty_before_change
FROM scm_order_item
JOIN scm_order o ON o.tenant_id = scm_order_item.tenant_id AND o.id = scm_order_item.order_id
WHERE scm_order_item.pricing_base_qty > 0 AND o.status <> 'CLOSED'
  AND EXISTS (SELECT 1 FROM scm_trade_doc d JOIN scm_trade_doc_item t ON t.tenant_id = d.tenant_id AND t.doc_id = d.id
              WHERE t.tenant_id = scm_order_item.tenant_id AND t.order_item_id = scm_order_item.id AND t.amount_fc IS NULL
                AND COALESCE(d.post_time, d.create_time) >= (
    SELECT MAX(c.approve_time) FROM scm_order_change c
    WHERE c.tenant_id = scm_order_item.tenant_id AND c.order_id = scm_order_item.order_id AND c.status = 'APPROVED'
      AND c.id > COALESCE((SELECT MAX(a.change_id) FROM scm_order_change_item a WHERE a.tenant_id = scm_order_item.tenant_id
                           AND a.order_item_id = scm_order_item.id AND a.action = 'ADD'), 0)
      AND (EXISTS (SELECT 1 FROM scm_order_change_item x WHERE x.tenant_id = c.tenant_id AND x.change_id = c.id
                   AND x.order_item_id = scm_order_item.id AND x.action = 'MODIFY' AND (x.new_qty <> x.old_qty OR x.new_price <> x.old_price))
        OR ((COALESCE(c.old_whole_discount, 0) <> 0 OR COALESCE(c.new_whole_discount, 0) <> 0 OR scm_order_item.discount_share <> 0)
            AND (COALESCE(c.old_whole_discount, 0) <> COALESCE(c.new_whole_discount, 0)
              OR EXISTS (SELECT 1 FROM scm_order_change_item x WHERE x.tenant_id = c.tenant_id AND x.change_id = c.id
                         AND (x.action <> 'MODIFY' OR x.new_qty <> x.old_qty OR x.new_price <> x.old_price)))))))
ORDER BY scm_order_item.tenant_id, scm_order_item.order_id, scm_order_item.id;

-- 以下清单只读，供升级后人工核对，见 sql/upgrade/README.md「返工、拆分和检验方案核对」。
-- 1. 返工单拆分树中类型、产品或用料不符的工单，不计入处置要求的返工数量。
WITH RECURSIVE rework_tree AS (
    SELECT w.tenant_id, w.id, w.id AS root_id, w.material_id AS rework_material_id
    FROM mes_work_order w
    WHERE w.wo_type = 'REWORK' AND w.source <> 'SPLIT'
    UNION ALL
    SELECT c.tenant_id, c.id, t.root_id, t.rework_material_id
    FROM rework_tree t
    JOIN mes_work_order c ON c.tenant_id = t.tenant_id AND c.source_wo_id = t.id AND c.source = 'SPLIT'
)
SELECT w.tenant_id, r.wo_no AS rework_wo_no, w.wo_no, w.status, w.qty, t.rework_material_id, w.material_id,
       CASE WHEN w.material_id <> t.rework_material_id THEN 'DIFFERENT_PRODUCT'
            WHEN w.wo_type <> 'REWORK' THEN 'NORMAL_TYPE'
            WHEN w.status IN ('COMPLETED', 'CLOSED') THEN 'NOT_CONSUMED' ELSE 'WRONG_MATERIALS' END AS reason
FROM rework_tree t
JOIN mes_work_order w ON w.tenant_id = t.tenant_id AND w.id = t.id
JOIN mes_work_order r ON r.tenant_id = t.tenant_id AND r.id = t.root_id
WHERE w.material_id <> t.rework_material_id OR w.wo_type <> 'REWORK'
   OR NOT EXISTS (SELECT 1 FROM mes_wo_material m WHERE m.tenant_id = w.tenant_id AND m.wo_id = w.id AND m.material_id = w.material_id
                   AND CASE WHEN w.status IN ('COMPLETED', 'CLOSED') THEN m.issued_qty - w.finished_qty - w.scrap_qty ELSE m.unit_qty - 1 END >= 0)
ORDER BY w.tenant_id, t.root_id, w.id;

-- 2. 母单已被旧版删除的拆分子单。rework_qty 不为空时，处置仍引用该母单，需要核对返工数量。
SELECT w.tenant_id, w.wo_no, w.wo_type, w.status, w.qty, w.material_id, w.source_wo_id AS missing_parent_id,
       COALESCE((SELECT SUM(l.qty) FROM qms_ncr_line l WHERE l.tenant_id = w.tenant_id AND l.rework_wo_id = w.source_wo_id),
                (SELECT SUM(n.qty) FROM qms_ncr n WHERE n.tenant_id = w.tenant_id AND n.rework_wo_id = w.source_wo_id)) AS rework_qty
FROM mes_work_order w
WHERE w.source = 'SPLIT' AND w.source_wo_id IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM mes_work_order p WHERE p.tenant_id = w.tenant_id AND p.id = w.source_wo_id)
ORDER BY w.tenant_id, w.id;

-- 3. 含定量项目、允收数超过实测值上限的固定抽样方案，全部超差也无法判退，须修改后才能继续检验。
SELECT p.tenant_id, p.id AS plan_id, p.name, p.fixed_qty, p.accept_qty
FROM qms_inspection_plan p
WHERE p.sampling_mode = 'FIXED' AND p.accept_qty >= 200
  AND EXISTS (SELECT 1 FROM qms_inspection_plan_item i WHERE i.tenant_id = p.tenant_id AND i.plan_id = p.id AND i.method = 'QUANTITATIVE')
ORDER BY p.tenant_id, p.id;

-- 4. 检验物料与工单当前产品不同的已确认成品检验（检验后更换过产品），不再用于放行现在的产品。
SELECT i.tenant_id, i.insp_no, w.wo_no, w.status, i.material_id AS inspected_material_id, w.material_id, i.inspect_qty, w.finished_qty
FROM mes_inspection i
JOIN mes_work_order w ON w.tenant_id = i.tenant_id AND w.id = i.wo_id
WHERE i.type = 'FQC' AND i.status = 'CONFIRMED' AND i.material_id <> w.material_id
ORDER BY i.tenant_id, i.id;

-- 序列号物料有小数的冻结，无法按整件办理出库，须在库存冻结中手工放行，再按实物办理报废出库或退货。
SELECT h.tenant_id, h.id AS hold_id, m.code, h.status, h.source_no, h.insp_no, h.qty
FROM wms_stock_hold h
JOIN wms_material m ON m.tenant_id = h.tenant_id AND m.id = h.material_id
WHERE m.serial_enabled = 1 AND h.qty > 0 AND h.qty <> FLOOR(h.qty) AND h.status IN ('PENDING', 'REJECTED', 'SCRAPPING')
ORDER BY h.tenant_id, h.id;

-- 5. 多收多付转入的预收预付已被单独删除的收付款单。单据的核销仍有效，删除收付款单只撤销一次核销，不会重复冲回。
SELECT s.tenant_id, s.settle_no, s.kind, s.partner_id, s.amount, s.advance_amount, s.advance_id AS missing_advance_id, s.voucher_id
FROM fin_settlement s
WHERE s.advance_id IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM fin_advance a WHERE a.tenant_id = s.tenant_id AND a.id = s.advance_id)
ORDER BY s.tenant_id, s.id;

SET SESSION cte_max_recursion_depth = 100000;
-- 旧版退货单上的优惠是按四位单价倒推的显示额，改价后还按混合单价计算，不能当作合同实际消耗的优惠（没有改过价的订单也有舍入差）。
-- 改为按正式出入库单的顺序逐笔重放已消耗优惠，重放后的数量、已消耗优惠与订单行完全一致时才采用。
DROP TEMPORARY TABLE IF EXISTS lemon_refund_replay;
CREATE TEMPORARY TABLE lemon_refund_replay AS
WITH RECURSIVE posting AS (
    SELECT s.*, ROW_NUMBER() OVER (PARTITION BY s.tenant_id, s.id ORDER BY s.doc_id, s.line_id) AS seq,
           COUNT(*) OVER (PARTITION BY s.tenant_id, s.id) AS line_count,
           CASE WHEN s.matches_order = 0 OR s.qty <= 0 OR s.exchange_rate <= 0 OR s.discount_adjust <> 0 OR s.discount_share < 0 THEN 0
                WHEN s.op <> 'IN' OR s.discount_share_fc IS NOT NULL THEN 1
                WHEN ROUND(s.share_fc * s.exchange_rate, 2) <> s.discount_share
                  OR ROUND((s.share_fc + 0.01) * s.exchange_rate, 2) = s.discount_share
                  OR (s.share_fc > 0 AND ROUND((s.share_fc - 0.01) * s.exchange_rate, 2) = s.discount_share) THEN 0
                ELSE 1 END AS valid
    FROM (
        SELECT i.tenant_id, i.id, d.id AS doc_id, t.id AS line_id, t.qty, d.exchange_rate, d.discount_adjust, t.discount_share, t.discount_share_fc,
               CASE WHEN d.kind IN ('PURCHASE_IN', 'SALES_OUT') THEN 'IN' WHEN d.replenish = 1 THEN 'REPLENISH' ELSE 'REFUND' END AS op,
               CASE WHEN d.currency = o.currency AND t.material_id = i.material_id
                          AND ((o.kind = 'PURCHASE' AND d.kind IN ('PURCHASE_IN', 'PURCHASE_RETURN'))
                            OR (o.kind = 'SALES' AND d.kind IN ('SALES_OUT', 'SALES_RETURN'))) THEN 1 ELSE 0 END AS matches_order,
               COALESCE(t.discount_share_fc, ROUND(CAST(t.discount_share AS DECIMAL(38, 12)) / NULLIF(d.exchange_rate, 0), 2), 0) AS share_fc
        FROM scm_order_item i
        JOIN scm_order o ON o.tenant_id = i.tenant_id AND o.id = i.order_id
        JOIN scm_trade_doc_item t ON t.tenant_id = i.tenant_id AND t.order_item_id = i.id
        JOIN scm_trade_doc d ON d.tenant_id = i.tenant_id AND d.id = t.doc_id AND d.order_id = i.order_id
        WHERE i.return_share_status IN (0, 1) AND i.return_qty <> i.replenish_qty
    ) s
), replay AS (
    SELECT tenant_id, id, seq, line_count, CASE WHEN op = 'IN' THEN valid ELSE 0 END AS valid,
           CAST(share_fc AS DECIMAL(18, 2)) AS done_share, CAST(qty AS DECIMAL(18, 4)) AS shipped_qty,
           CAST(qty AS DECIMAL(18, 4)) AS net_qty, CAST(0 AS DECIMAL(18, 2)) AS refund_share
    FROM posting WHERE seq = 1
    UNION ALL
    SELECT p.tenant_id, p.id, p.seq, p.line_count, CASE WHEN r.valid = 1 AND p.valid = 1 THEN 1 ELSE 0 END,
           CAST(CASE WHEN p.op = 'IN' THEN r.done_share + p.share_fc
                     WHEN p.op = 'REFUND' OR r.done_share <= 0 OR r.shipped_qty <= 0 THEN r.done_share
                     WHEN p.qty >= r.shipped_qty THEN 0
                     ELSE r.done_share - ROUND(r.done_share * p.qty / r.shipped_qty, 2) END AS DECIMAL(18, 2)),
           CAST(CASE p.op WHEN 'IN' THEN r.shipped_qty + p.qty WHEN 'REPLENISH' THEN r.shipped_qty - p.qty ELSE r.shipped_qty END AS DECIMAL(18, 4)),
           CAST(CASE WHEN p.op = 'IN' THEN r.net_qty + p.qty ELSE r.net_qty - p.qty END AS DECIMAL(18, 4)),
           CAST(CASE WHEN p.op <> 'REFUND' OR r.done_share <= r.refund_share OR r.net_qty <= 0 THEN r.refund_share
                     WHEN p.qty >= r.net_qty THEN r.done_share
                     ELSE r.refund_share + ROUND((r.done_share - r.refund_share) * p.qty / r.net_qty, 2) END AS DECIMAL(18, 2))
    FROM replay r
    JOIN posting p ON p.tenant_id = r.tenant_id AND p.id = r.id AND p.seq = r.seq + 1
), documents AS (
    SELECT tenant_id, id, SUM(share_fc) AS document_share, SUM(CASE WHEN discount_share_fc IS NULL THEN 1 ELSE 0 END) AS legacy_lines
    FROM posting WHERE op = 'REFUND'
    GROUP BY tenant_id, id
)
SELECT i.tenant_id, i.id, s.document_share, s.legacy_lines,
       CASE WHEN r.valid = 1 AND r.done_share = i.done_share AND r.shipped_qty = i.done_qty - i.replenish_qty
                 AND r.net_qty = i.done_qty - i.return_qty AND r.refund_share BETWEEN 0 AND i.done_share THEN r.refund_share END AS refund_share
FROM scm_order_item i
JOIN documents s ON s.tenant_id = i.tenant_id AND s.id = i.id
LEFT JOIN replay r ON r.tenant_id = i.tenant_id AND r.id = i.id AND r.seq = r.line_count;

-- 历史退款按正式退货行逐笔折回订单币。补收/补发已冲减 done_share，不能再次计入 return_share。
-- 旧版库没有原币行优惠，须确认本位币按单据汇率只能由唯一的原币分值产生。
-- 第四轮已记账的行优惠是实际优惠，可能包含手工调整，不用它覆盖订单合同上的退款余额。
DROP TEMPORARY TABLE IF EXISTS lemon_refund_reconciliation;
CREATE TEMPORARY TABLE lemon_refund_reconciliation AS
WITH refund_line AS (
    SELECT i.id, i.tenant_id, t.qty, d.exchange_rate, t.discount_share, t.discount_share_fc,
           CASE WHEN d.currency = o.currency AND t.material_id = i.material_id
                      AND ((o.kind = 'PURCHASE' AND d.kind = 'PURCHASE_RETURN')
                        OR (o.kind = 'SALES' AND d.kind = 'SALES_RETURN')) THEN 1 ELSE 0 END AS matches_order,
           ROUND(CAST(t.discount_share AS DECIMAL(38, 12)) / NULLIF(d.exchange_rate, 0), 2) AS share_fc
    FROM scm_order_item i
    JOIN scm_order o ON o.tenant_id = i.tenant_id AND o.id = i.order_id
    JOIN scm_trade_doc_item t ON t.tenant_id = i.tenant_id AND t.order_item_id = i.id
    JOIN scm_trade_doc d ON d.tenant_id = i.tenant_id AND d.id = t.doc_id AND d.order_id = i.order_id
    WHERE i.return_share_status = 0 AND d.kind IN ('PURCHASE_RETURN', 'SALES_RETURN') AND d.replenish = 0
), refunds AS (
    SELECT tenant_id, id, SUM(qty) AS refund_qty, COUNT(*) AS line_count,
           COUNT(discount_share_fc) AS recorded_lines, SUM(share_fc) AS legacy_share,
           MIN(CASE WHEN matches_order = 0 OR qty <= 0 OR exchange_rate <= 0 OR discount_share < 0 THEN 0
                    WHEN discount_share_fc IS NOT NULL THEN 1
                    WHEN ROUND(share_fc * exchange_rate, 2) <> discount_share
                      OR ROUND((share_fc + 0.01) * exchange_rate, 2) = discount_share
                      OR (share_fc > 0 AND ROUND((share_fc - 0.01) * exchange_rate, 2) = discount_share) THEN 0
                    ELSE 1 END) AS reliable
    FROM refund_line
    GROUP BY tenant_id, id
)
SELECT i.tenant_id, i.id, r.refund_qty, r.legacy_share, x.refund_share,
       CASE WHEN i.return_qty < i.replenish_qty OR i.return_qty > i.done_qty
                  OR i.return_qty - i.replenish_qty <> COALESCE(r.refund_qty, 0) THEN 'QUANTITY_MISMATCH'
            WHEN i.return_share < 0 OR i.return_share > i.done_share THEN 'INVALID_BALANCE'
            WHEN r.recorded_lines = r.line_count THEN 'KEEP'
            WHEN r.recorded_lines > 0 THEN 'MIXED_HISTORY'
            WHEN i.done_share = 0 AND r.legacy_share = 0 THEN 'KEEP'
            WHEN x.refund_share IS NULL AND (r.reliable <> 1 OR r.legacy_share IS NULL) THEN 'CHECK_SOURCE_OR_RATE'
            WHEN x.refund_share IS NULL THEN 'HISTORY_MISMATCH'
            WHEN i.return_share <> 0 AND i.return_share <> x.refund_share THEN 'EXISTING_BALANCE'
            ELSE 'REPLAY' END AS decision
FROM scm_order_item i
LEFT JOIN refunds r ON r.tenant_id = i.tenant_id AND r.id = i.id
LEFT JOIN lemon_refund_replay x ON x.tenant_id = i.tenant_id AND x.id = i.id
WHERE i.return_share_status = 0 AND (i.return_qty <> i.replenish_qty OR r.id IS NOT NULL OR i.return_share <> 0);

UPDATE scm_order_item i
JOIN lemon_refund_reconciliation r ON i.tenant_id = r.tenant_id AND i.id = r.id
SET i.return_share = CASE WHEN r.decision = 'REPLAY' THEN r.refund_share ELSE i.return_share END,
    i.return_share_status = CASE WHEN r.decision IN ('REPLAY','KEEP') THEN 1 ELSE -1 END
WHERE i.return_share_status = 0;

-- 只有首次升级且没有退款的旧行仍为 0。重跑时不覆盖已核对、新增或已人工处理的行。
UPDATE scm_order_item SET return_share_status = 1 WHERE return_share_status = 0;

-- 本脚本的早期开发版曾把显示优惠（降价后可能为 0）当作合同优惠并标为已核对。这里只列出仍等于显示优惠、
-- 且与重放结果不同的行，不自动改写，以免覆盖人工核对的结果。suggested_share 为空时须按原始凭证核对。
SELECT i.tenant_id, o.order_no, i.order_id, i.id AS order_item_id, i.done_share, i.return_share, x.refund_share AS suggested_share,
       'DISPLAYED_SHARE_VERIFIED' AS reason
FROM scm_order_item i
JOIN lemon_refund_replay x ON x.tenant_id = i.tenant_id AND x.id = i.id
JOIN scm_order o ON o.tenant_id = i.tenant_id AND o.id = i.order_id
WHERE i.return_share_status = 1 AND i.done_share <> 0 AND x.legacy_lines > 0 AND i.return_share = x.document_share
  AND (x.refund_share IS NULL OR x.refund_share <> i.return_share)
ORDER BY i.tenant_id, i.order_id, i.id;

-- 待核对清单。后续重跑仍列出未处理订单；只有本次执行的回填候选有明细诊断。
SELECT i.tenant_id, o.order_no, i.order_id, i.id AS order_item_id, i.material_id, o.currency,
       i.return_qty - i.replenish_qty AS refund_qty, r.refund_qty AS document_qty,
       i.done_share, i.return_share, r.legacy_share, COALESCE(r.decision, 'REVIEW_REQUIRED') AS reason
FROM scm_order_item i
LEFT JOIN scm_order o ON o.tenant_id = i.tenant_id AND o.id = i.order_id
LEFT JOIN lemon_refund_reconciliation r ON r.tenant_id = i.tenant_id AND r.id = i.id
WHERE i.return_share_status = -1
ORDER BY i.tenant_id, i.order_id, i.id;
DROP TEMPORARY TABLE IF EXISTS lemon_refund_reconciliation;
DROP TEMPORARY TABLE IF EXISTS lemon_refund_replay;
