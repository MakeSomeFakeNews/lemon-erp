-- 工序委外：工艺路线和工单工序的委外设置，工序委外单、收发记录，字典、菜单。

CREATE TABLE IF NOT EXISTS mes_op_outsource (
    id               BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id        BIGINT NOT NULL DEFAULT 1 COMMENT '租户ID',
    order_no         VARCHAR(32)  NOT NULL COMMENT '工序委外单号',
    supplier_id      BIGINT       NOT NULL COMMENT '加工商（供应商）',
    order_date       DATE         NOT NULL COMMENT '委外日期',
    due_date         DATE                  DEFAULT NULL COMMENT '要求收回日期',
    status           VARCHAR(16)  NOT NULL COMMENT '状态(字典 mes_op_outsource_status) DRAFT草稿 APPROVING审批中 EXECUTING执行中 DONE已完成 CLOSED已关闭',
    flow_instance_id VARCHAR(64)           DEFAULT NULL COMMENT '审批流程实例',
    remark           VARCHAR(255)          DEFAULT NULL COMMENT '备注',
    dept_id          BIGINT                DEFAULT NULL COMMENT '制单人部门',
    create_by        BIGINT                DEFAULT NULL COMMENT '制单人',
    create_time      DATETIME              DEFAULT NULL COMMENT '创建时间',
    update_time      DATETIME              DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_op_outsource_no (order_no, tenant_id),
    KEY idx_op_outsource_status (status, due_date),
    KEY idx_op_outsource_supplier (supplier_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '工序委外单';

CREATE TABLE IF NOT EXISTS mes_op_outsource_item (
    id           BIGINT         NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id    BIGINT NOT NULL DEFAULT 1 COMMENT '租户ID',
    order_id     BIGINT         NOT NULL COMMENT '工序委外单',
    wo_id        BIGINT         NOT NULL COMMENT '生产工单',
    op_id        BIGINT         NOT NULL COMMENT '工单工序',
    qty          DECIMAL(18, 4) NOT NULL COMMENT '委外数量',
    price        DECIMAL(18, 4) NOT NULL DEFAULT 0 COMMENT '含税加工单价（元 / 合格品）',
    tax_rate     DECIMAL(5, 2)  NOT NULL DEFAULT 0 COMMENT '税率（%）',
    sent_qty     DECIMAL(18, 4) NOT NULL DEFAULT 0 COMMENT '累计发出，在加工商处 = 发出 - 合格 - 报废 - 未加工退回 - 待检',
    good_qty     DECIMAL(18, 4) NOT NULL DEFAULT 0 COMMENT '累计收回合格',
    scrap_qty    DECIMAL(18, 4) NOT NULL DEFAULT 0 COMMENT '累计加工报废',
    returned_qty DECIMAL(18, 4) NOT NULL DEFAULT 0 COMMENT '累计未加工退回，可以再次发出',
    checking_qty DECIMAL(18, 4) NOT NULL DEFAULT 0 COMMENT '收回待检',
    remark       VARCHAR(255)            DEFAULT NULL COMMENT '备注',
    create_time  DATETIME                DEFAULT NULL COMMENT '创建时间',
    update_time  DATETIME                DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_op_outsource_item_order (order_id),
    KEY idx_op_outsource_item_op (op_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '工序委外单明细';

CREATE TABLE IF NOT EXISTS mes_op_outsource_log (
    id            BIGINT         NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id     BIGINT NOT NULL DEFAULT 1 COMMENT '租户ID',
    doc_no        VARCHAR(32)    NOT NULL COMMENT '收发单号，同一次收发的各道工序相同',
    order_id      BIGINT         NOT NULL COMMENT '工序委外单',
    item_id       BIGINT         NOT NULL COMMENT '工序委外单明细',
    kind          VARCHAR(16)    NOT NULL COMMENT '种类(字典 mes_op_outsource_move) SEND发出 RECEIVE收回',
    biz_date      DATE           NOT NULL COMMENT '业务日期',
    qty           DECIMAL(18, 4) NOT NULL COMMENT '发出数量 / 收回数量合计',
    good_qty      DECIMAL(18, 4) NOT NULL DEFAULT 0 COMMENT '收回合格（检验后增加）',
    scrap_qty     DECIMAL(18, 4) NOT NULL DEFAULT 0 COMMENT '加工报废',
    returned_qty  DECIMAL(18, 4) NOT NULL DEFAULT 0 COMMENT '未加工退回',
    checking_qty  DECIMAL(18, 4) NOT NULL DEFAULT 0 COMMENT '待检，检验后减少',
    inspection_id BIGINT                  DEFAULT NULL COMMENT '收回检验单',
    remark        VARCHAR(255)            DEFAULT NULL COMMENT '备注',
    create_by     BIGINT                  DEFAULT NULL COMMENT '经办人',
    create_time   DATETIME                DEFAULT NULL COMMENT '创建时间',
    update_time   DATETIME                DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_op_outsource_log_order (order_id),
    KEY idx_op_outsource_log_item (item_id, kind)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '工序委外收发记录';

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_bom_op' AND column_name = 'outsource'),
    'SELECT 1', 'ALTER TABLE mes_bom_op ADD COLUMN outsource TINYINT NOT NULL DEFAULT 0 COMMENT ''委外工序 1是：发给加工商加工，排程按加工天数、不占用工作中心'' AFTER first_article, ADD COLUMN outsource_supplier_id BIGINT DEFAULT NULL COMMENT ''默认加工商'' AFTER outsource, ADD COLUMN outsource_price DECIMAL(18, 4) DEFAULT NULL COMMENT ''默认含税加工单价（元 / 合格品）'' AFTER outsource_supplier_id, ADD COLUMN outsource_days INT DEFAULT NULL COMMENT ''加工天数（发出到收回）'' AFTER outsource_price, ADD COLUMN outsource_qc TINYINT NOT NULL DEFAULT 0 COMMENT ''收回检验 1是：收回后先检验，合格才计入工序进度'' AFTER outsource_days');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_wo_op' AND column_name = 'outsource'),
    'SELECT 1', 'ALTER TABLE mes_wo_op ADD COLUMN outsource TINYINT NOT NULL DEFAULT 0 COMMENT ''委外工序 1是：发给加工商加工，排程按加工天数、不占用工作中心'' AFTER first_article, ADD COLUMN outsource_supplier_id BIGINT DEFAULT NULL COMMENT ''默认加工商'' AFTER outsource, ADD COLUMN outsource_price DECIMAL(18, 4) DEFAULT NULL COMMENT ''默认含税加工单价（元 / 合格品）'' AFTER outsource_supplier_id, ADD COLUMN outsource_days INT DEFAULT NULL COMMENT ''加工天数（发出到收回）'' AFTER outsource_price, ADD COLUMN outsource_qc TINYINT NOT NULL DEFAULT 0 COMMENT ''收回检验 1是：收回后先检验，合格才计入工序进度'' AFTER outsource_days, ADD COLUMN outsource_open_qty DECIMAL(18, 4) NOT NULL DEFAULT 0 COMMENT ''正在委外的数量（在加工商处 + 收回待检），与本厂报工共用上道工序的合格数'' AFTER outsource_qc');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_report' AND column_name = 'outsource_log_id'),
    'SELECT 1', 'ALTER TABLE mes_report ADD COLUMN outsource_log_id BIGINT DEFAULT NULL COMMENT ''工序委外的收回记录'' AFTER hours');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_inspection' AND column_name = 'outsource_log_id'),
    'SELECT 1', 'ALTER TABLE mes_inspection ADD COLUMN outsource_log_id BIGINT DEFAULT NULL COMMENT ''工序委外的收回记录'' AFTER wo_op_id');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'mes_report' AND index_name = 'idx_report_outsource'),
    'SELECT 1', 'ALTER TABLE mes_report ADD INDEX idx_report_outsource (outsource_log_id)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

INSERT INTO sys_dict_type (id, name, type, kind, status, remark, create_time, update_time)
SELECT g.* FROM (
    SELECT 233 AS id, '工序委外状态' AS name, 'mes_op_outsource_status' AS type, 'SYSTEM' AS kind, 1 AS status, '工序委外单的状态' AS remark, NOW() AS create_time, NOW() AS update_time
    UNION ALL SELECT 234 AS id, '工序委外收发' AS name, 'mes_op_outsource_move' AS type, 'SYSTEM' AS kind, 1 AS status, '工序委外的发出、收回' AS remark, NOW() AS create_time, NOW() AS update_time
) g WHERE NOT EXISTS (SELECT 1 FROM sys_dict_type x WHERE x.type = g.type);

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, tag_color, sort, status, builtin, create_time, update_time)
SELECT g.* FROM (
    SELECT 'mes_op_outsource_status' AS dict_type, '草稿' AS dict_label, 'DRAFT' AS dict_value, 'default' AS tag_color, 1 AS sort, 1 AS status, 1 AS builtin, NOW() AS create_time, NOW() AS update_time
    UNION ALL SELECT 'mes_op_outsource_status' AS dict_type, '审批中' AS dict_label, 'APPROVING' AS dict_value, 'processing' AS tag_color, 2 AS sort, 1 AS status, 1 AS builtin, NOW() AS create_time, NOW() AS update_time
    UNION ALL SELECT 'mes_op_outsource_status' AS dict_type, '执行中' AS dict_label, 'EXECUTING' AS dict_value, 'blue' AS tag_color, 3 AS sort, 1 AS status, 1 AS builtin, NOW() AS create_time, NOW() AS update_time
    UNION ALL SELECT 'mes_op_outsource_status' AS dict_type, '已完成' AS dict_label, 'DONE' AS dict_value, 'green' AS tag_color, 4 AS sort, 1 AS status, 1 AS builtin, NOW() AS create_time, NOW() AS update_time
    UNION ALL SELECT 'mes_op_outsource_status' AS dict_type, '已关闭' AS dict_label, 'CLOSED' AS dict_value, 'default' AS tag_color, 5 AS sort, 1 AS status, 1 AS builtin, NOW() AS create_time, NOW() AS update_time
    UNION ALL SELECT 'mes_op_outsource_move' AS dict_type, '发出' AS dict_label, 'SEND' AS dict_value, 'orange' AS tag_color, 1 AS sort, 1 AS status, 1 AS builtin, NOW() AS create_time, NOW() AS update_time
    UNION ALL SELECT 'mes_op_outsource_move' AS dict_type, '收回' AS dict_label, 'RECEIVE' AS dict_value, 'green' AS tag_color, 2 AS sort, 1 AS status, 1 AS builtin, NOW() AS create_time, NOW() AS update_time
) g WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data x WHERE x.dict_type = g.dict_type AND x.dict_value = g.dict_value);

INSERT INTO sys_menu (id, parent_id, name, type, path, component, perms, icon, sort, visible, status, create_time, update_time)
SELECT 481, p.parent_id, '工序委外', 'C', 'op-outsource', 'mes/opOutsource/index', 'mes:opOutsource:list', 'SwapOutlined', 5, 1, 1, NOW(), NOW()
FROM sys_menu p WHERE p.perms = 'mes:wo:list' AND p.type = 'C'
AND NOT EXISTS (SELECT 1 FROM sys_menu x WHERE x.id = 481 OR x.perms = 'mes:opOutsource:list');

INSERT INTO sys_menu (id, parent_id, name, type, path, component, perms, icon, sort, visible, status, create_time, update_time)
SELECT 4810, p.id, '委外单维护', 'F', NULL, NULL, 'mes:opOutsource:add', NULL, 1, 1, 1, NOW(), NOW()
FROM sys_menu p WHERE p.perms = 'mes:opOutsource:list'
AND NOT EXISTS (SELECT 1 FROM sys_menu x WHERE x.id = 4810 OR x.perms = 'mes:opOutsource:add');

INSERT INTO sys_menu (id, parent_id, name, type, path, component, perms, icon, sort, visible, status, create_time, update_time)
SELECT 4811, p.id, '发出与收回', 'F', NULL, NULL, 'mes:opOutsource:move', NULL, 2, 1, 1, NOW(), NOW()
FROM sys_menu p WHERE p.perms = 'mes:opOutsource:list'
AND NOT EXISTS (SELECT 1 FROM sys_menu x WHERE x.id = 4811 OR x.perms = 'mes:opOutsource:move');

-- 包含「生产工单」的套餐加入
INSERT INTO sys_tenant_package_menu (package_id, menu_id)
SELECT p.package_id, n.id FROM sys_tenant_package_menu p
JOIN sys_menu b ON b.id = p.menu_id AND b.perms = 'mes:wo:list'
JOIN sys_menu n ON n.perms IN ('mes:opOutsource:list', 'mes:opOutsource:add', 'mes:opOutsource:move')
WHERE NOT EXISTS (SELECT 1 FROM sys_tenant_package_menu x WHERE x.package_id = p.package_id AND x.menu_id = n.id);

-- 授权：能查看生产工单的内置角色，按职责分配按钮
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.id, n.id FROM sys_role r
JOIN sys_role_menu rm ON rm.role_id = r.id
JOIN sys_menu b ON b.id = rm.menu_id AND b.perms = 'mes:wo:list'
JOIN sys_menu n ON (n.perms = 'mes:opOutsource:list' AND r.code IN ('common', 'gm', 'planner', 'workshop'))
    OR (n.perms = 'mes:opOutsource:add' AND r.code = 'planner')
    OR (n.perms = 'mes:opOutsource:move' AND r.code IN ('planner', 'workshop'))
    OR (n.perms IN ('mes:opOutsource:list', 'mes:opOutsource:add', 'mes:opOutsource:move') AND r.code = 'admin' AND r.tenant_id <> 1)
WHERE NOT EXISTS (SELECT 1 FROM sys_role_menu x WHERE x.role_id = r.id AND x.menu_id = n.id);

-- 内置审批流程（未发布），平台和各租户各一份
INSERT INTO wf_model (tenant_id, model_key, name, category, sort, status, design_json, remark, create_time, update_time)
SELECT t.id, 'mes_op_outsource', '工序委外审批', 'PRODUCTION', 33, 1, '{"form": [], "flow": {"id": "start", "type": "START", "name": "发起人", "next": {"id": "leader", "type": "APPROVER", "name": "部门主管审批", "assignee": {"type": "DEPT_LEADER", "ids": [], "names": [], "level": 1}, "approveMode": "OR", "emptyAction": "TO_ADMIN", "next": null}}}', '内置流程（未发布）：部门主管审批。发布后工序委外单提交需审批，通过后才能发出；流程变量 amount（含税加工费）、totalQty、supplierName、orderNo', NOW(), NOW()
FROM sys_tenant t
WHERE NOT EXISTS (SELECT 1 FROM wf_model x WHERE x.tenant_id = t.id AND x.model_key = 'mes_op_outsource');

-- ---------------------------------------------------- 加工费：应付来源、工单成本、标准成本

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_report' AND column_name = 'outsource_amount'),
    'SELECT 1', 'ALTER TABLE mes_report ADD COLUMN outsource_amount DECIMAL(18, 2) DEFAULT NULL COMMENT ''工序委外的含税加工费（合格数 × 含税单价），应付单（OP_OUTSOURCE）以本记录为来源'' AFTER outsource_log_id, ADD COLUMN outsource_tax DECIMAL(18, 2) DEFAULT NULL COMMENT ''其中税额'' AFTER outsource_amount, ADD COLUMN outsource_cost DECIMAL(18, 2) DEFAULT NULL COMMENT ''计入工单成本的加工费：不含税金额，小规模纳税人为含税金额'' AFTER outsource_tax');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_wo_doc' AND column_name = 'outsource_cost'),
    'SELECT 1', 'ALTER TABLE mes_wo_doc ADD COLUMN outsource_cost DECIMAL(18, 2) DEFAULT NULL COMMENT ''完工入库的工序委外加工费'' AFTER overhead_cost');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'fin_wo_cost' AND column_name = 'outsource_cost'),
    'SELECT 1', 'ALTER TABLE fin_wo_cost ADD COLUMN outsource_cost DECIMAL(18, 2) NOT NULL DEFAULT 0 COMMENT ''本期工序委外加工费'' AFTER overhead_cost');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'fin_std_cost' AND column_name = 'outsource_cost'),
    'SELECT 1', 'ALTER TABLE fin_std_cost ADD COLUMN outsource_cost DECIMAL(18, 6) NOT NULL DEFAULT 0 COMMENT ''单位工序委外加工费（不含税，小规模纳税人含税）'' AFTER overhead_cost');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

ALTER TABLE fin_std_cost MODIFY COLUMN unit_cost DECIMAL(18, 6) NOT NULL DEFAULT 0 COMMENT '单位标准成本 = 材料 + 人工 + 制造费用 + 委外加工费';

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, tag_color, sort, status, builtin, create_time, update_time)
SELECT 'fin_bill_source', '工序委外', 'OP_OUTSOURCE', 'orange', 20, 1, 1, NOW(), NOW()
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'fin_bill_source' AND dict_value = 'OP_OUTSOURCE');
