-- 生产与质量（v1.4.1 之后）：工序委外、派工与班次、倒冲领料、MRP 分时段、设备点检，不合格品拆分处置、检验任务、出货检验、批次追溯，撤销报工。
-- 可重复执行。PostgreSQL 使用 postgresql 目录下的同名脚本
SET NAMES utf8mb4;

-- ---------------------------------------------------- 工序委外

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

-- ---------------------------------------------------- 派工、班次

CREATE TABLE IF NOT EXISTS mes_dispatch (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id BIGINT NOT NULL DEFAULT 1 COMMENT '租户ID',
    wo_id BIGINT NOT NULL COMMENT '生产工单',
    op_id BIGINT NOT NULL COMMENT '工单工序',
    user_id BIGINT DEFAULT NULL COMMENT '派给的人员，填写时只有本人能看到',
    dept_id BIGINT DEFAULT NULL COMMENT '派给的班组（部门），没有填写人员时成员都能看到',
    equipment_id BIGINT DEFAULT NULL COMMENT '使用的设备',
    qty DECIMAL(18, 4) NOT NULL COMMENT '派工数量',
    good_qty DECIMAL(18, 4) NOT NULL DEFAULT 0 COMMENT '已报工合格数量',
    scrap_qty DECIMAL(18, 4) NOT NULL DEFAULT 0 COMMENT '已报工报废数量',
    hours DECIMAL(18, 4) NOT NULL DEFAULT 0 COMMENT '已报工工时',
    plan_date DATE DEFAULT NULL COMMENT '计划日期',
    shift_id BIGINT DEFAULT NULL COMMENT '班次，不指定为空',
    status VARCHAR(16) NOT NULL COMMENT '状态(字典 mes_dispatch_status) PENDING待完成 DONE已完成 CLOSED已取消',
    remark VARCHAR(255) DEFAULT NULL COMMENT '备注',
    create_by BIGINT DEFAULT NULL COMMENT '派工人',
    create_time DATETIME DEFAULT NULL COMMENT '创建时间',
    update_time DATETIME DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_dispatch_op (op_id, status),
    KEY idx_dispatch_wo (wo_id),
    KEY idx_dispatch_user (user_id, status),
    KEY idx_dispatch_dept (dept_id, status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '派工';

CREATE TABLE IF NOT EXISTS mes_shift (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id BIGINT NOT NULL DEFAULT 1 COMMENT '租户ID',
    name VARCHAR(32) NOT NULL COMMENT '班次名称，如 早班',
    start_time TIME NOT NULL COMMENT '开始时间',
    end_time TIME NOT NULL COMMENT '结束时间，不晚于开始时间时跨零点',
    hours DECIMAL(5, 2) NOT NULL COMMENT '每个资源的可用工时（扣除休息）',
    sort INT NOT NULL DEFAULT 0 COMMENT '排序',
    create_time DATETIME DEFAULT NULL COMMENT '创建时间',
    update_time DATETIME DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '生产班次';

-- ---------------------------------------------------- 设备点检

CREATE TABLE IF NOT EXISTS mes_check_item (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id BIGINT NOT NULL DEFAULT 1 COMMENT '租户ID',
    equipment_id BIGINT NOT NULL COMMENT '设备',
    seq INT NOT NULL COMMENT '序号',
    name VARCHAR(64) NOT NULL COMMENT '点检项目',
    method VARCHAR(16) NOT NULL COMMENT '检查方式 JUDGE判断 NUMBER数值',
    standard VARCHAR(255) DEFAULT NULL COMMENT '判断标准',
    lower_limit DECIMAL(18, 4) DEFAULT NULL COMMENT '下限',
    upper_limit DECIMAL(18, 4) DEFAULT NULL COMMENT '上限',
    unit VARCHAR(16) DEFAULT NULL COMMENT '单位',
    create_time DATETIME DEFAULT NULL COMMENT '创建时间',
    update_time DATETIME DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_check_item_equipment (equipment_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '设备点检项目';

CREATE TABLE IF NOT EXISTS mes_equipment_check (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id BIGINT NOT NULL DEFAULT 1 COMMENT '租户ID',
    equipment_id BIGINT NOT NULL COMMENT '设备',
    check_date DATE NOT NULL COMMENT '点检日期',
    result VARCHAR(16) NOT NULL COMMENT '结果(字典 mes_check_result) NORMAL正常 ABNORMAL异常',
    remark VARCHAR(255) DEFAULT NULL COMMENT '备注',
    maintenance_id BIGINT DEFAULT NULL COMMENT '异常报修的维修单',
    create_by BIGINT DEFAULT NULL COMMENT '点检人',
    create_time DATETIME DEFAULT NULL COMMENT '创建时间',
    update_time DATETIME DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_equipment_check_date (check_date, equipment_id),
    KEY idx_equipment_check_equipment (equipment_id, check_date)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '设备点检记录';

CREATE TABLE IF NOT EXISTS mes_equipment_check_item (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id BIGINT NOT NULL DEFAULT 1 COMMENT '租户ID',
    check_id BIGINT NOT NULL COMMENT '点检记录',
    seq INT NOT NULL COMMENT '序号',
    name VARCHAR(64) NOT NULL COMMENT '点检项目',
    method VARCHAR(16) NOT NULL COMMENT '检查方式 JUDGE判断 NUMBER数值',
    standard VARCHAR(255) DEFAULT NULL COMMENT '判断标准',
    lower_limit DECIMAL(18, 4) DEFAULT NULL COMMENT '下限',
    upper_limit DECIMAL(18, 4) DEFAULT NULL COMMENT '上限',
    unit VARCHAR(16) DEFAULT NULL COMMENT '单位',
    check_value DECIMAL(18, 4) DEFAULT NULL COMMENT '数值项目填写的数值',
    result VARCHAR(16) NOT NULL COMMENT '结果 NORMAL正常 ABNORMAL异常',
    remark VARCHAR(255) DEFAULT NULL COMMENT '异常说明',
    create_time DATETIME DEFAULT NULL COMMENT '创建时间',
    update_time DATETIME DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_equipment_check_item_check (check_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '设备点检逐项结果';

-- ---------------------------------------------------- 质量：不合格品处置明细、检验单不良明细、报工与成品检验的数量对应、出货检验的实物台账

CREATE TABLE IF NOT EXISTS qms_ncr_line (
    id                  BIGINT         NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id           BIGINT NOT NULL DEFAULT 1 COMMENT '租户ID',
    ncr_id              BIGINT         NOT NULL COMMENT '不合格品处理单',
    disposition         VARCHAR(16)    NOT NULL COMMENT '处置(字典 qms_disposition)',
    qty                 DECIMAL(18, 4) NOT NULL COMMENT '数量',
    rework_in_place     TINYINT        NOT NULL DEFAULT 0 COMMENT '返工方式 1在原工单内返工 0生成返工工单',
    rework_warehouse_id BIGINT                  DEFAULT NULL COMMENT '返工工单的完工入库仓库',
    rework_wo_id        BIGINT                  DEFAULT NULL COMMENT '返工工单',
    good_qty            DECIMAL(18, 4)          DEFAULT NULL COMMENT '挑选出的合格数量，其余重新评审',
    executed            TINYINT        NOT NULL DEFAULT 0 COMMENT '1已执行 0未执行（审批中、已拒绝、待录入挑选结果）',
    result_note         VARCHAR(255)            DEFAULT NULL COMMENT '执行结果',
    create_time         DATETIME                DEFAULT NULL COMMENT '创建时间',
    update_time         DATETIME                DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_ncr_line_ncr (ncr_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '不合格品处置明细';

CREATE TABLE IF NOT EXISTS qms_inspection_defect (
    id            BIGINT         NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id     BIGINT NOT NULL DEFAULT 1 COMMENT '租户ID',
    inspection_id BIGINT         NOT NULL COMMENT '检验单',
    defect_type   VARCHAR(32)    NOT NULL COMMENT '不良类型(字典 mes_defect_type)',
    qty           DECIMAL(18, 4) NOT NULL COMMENT '数量，同一件可能有多种不良，合计可以大于检验单的不良数量',
    create_time   DATETIME                DEFAULT NULL COMMENT '创建时间',
    update_time   DATETIME                DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_inspection_defect (inspection_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '检验单不良明细';

CREATE TABLE IF NOT EXISTS mes_report_inspection (
    id                   BIGINT         NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id            BIGINT         NOT NULL DEFAULT 1 COMMENT '租户ID',
    wo_id                BIGINT         NOT NULL COMMENT '工单',
    report_id            BIGINT                  DEFAULT NULL COMMENT '末道工序的报工，为空表示重复送检、没有对应的产品',
    inspection_id        BIGINT         NOT NULL COMMENT '检验这部分数量的成品检验单',
    source_inspection_id BIGINT                  DEFAULT NULL COMMENT '重新检验的（返工、复检）：原来的检验单，不再由它放行',
    qty                  DECIMAL(18, 4) NOT NULL COMMENT '数量',
    create_time          DATETIME                DEFAULT NULL COMMENT '创建时间',
    update_time          DATETIME                DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_report_inspection_wo (wo_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '报工与成品检验单的数量对应';

CREATE TABLE IF NOT EXISTS mes_oqc_lot (
    id                BIGINT         NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id         BIGINT         NOT NULL DEFAULT 1 COMMENT '租户ID',
    delivery_no       VARCHAR(32)    NOT NULL COMMENT '发货通知单号',
    warehouse_id      BIGINT         NOT NULL COMMENT '仓库',
    location_id       BIGINT         NOT NULL DEFAULT 0 COMMENT '库位，0 为未指定',
    material_id       BIGINT         NOT NULL COMMENT '物料',
    batch_no          VARCHAR(64)    NOT NULL DEFAULT '' COMMENT '批次号',
    serial_no         VARCHAR(64)    NOT NULL DEFAULT '' COMMENT '序列号，序列号管理的物料每件一行，未启用为空串',
    candidate_serials MEDIUMTEXT              DEFAULT NULL COMMENT '部分处置未指定实物时，剩余冻结数量可能涉及的序列号',
    inspection_id     BIGINT                  DEFAULT NULL COMMENT '放行的检验单（合格，或处理单让步接收、挑选合格），为空不能出库',
    ncr_inspection_id BIGINT                  DEFAULT NULL COMMENT '待处置的处理单来源的检验单，库存由它冻结',
    qty               DECIMAL(18, 4) NOT NULL COMMENT '数量',
    create_time       DATETIME                DEFAULT NULL COMMENT '创建时间',
    update_time       DATETIME                DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_oqc_lot_delivery (delivery_no),
    KEY idx_oqc_lot_hold (material_id, ncr_inspection_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '出货检验的实物台账';

-- ---------------------------------------------------- 已有的表增加字段、索引

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_bom_op' AND column_name = 'outsource'), 'SELECT 1',
'ALTER TABLE mes_bom_op
    ADD COLUMN outsource TINYINT NOT NULL DEFAULT 0 COMMENT ''委外工序 1是：发给加工商加工，排程按加工天数、不占用工作中心'' AFTER first_article,
    ADD COLUMN outsource_supplier_id BIGINT DEFAULT NULL COMMENT ''默认加工商'' AFTER outsource,
    ADD COLUMN outsource_price DECIMAL(18, 4) DEFAULT NULL COMMENT ''默认含税加工单价（元 / 合格品）'' AFTER outsource_supplier_id,
    ADD COLUMN outsource_days INT DEFAULT NULL COMMENT ''加工天数（发出到收回）'' AFTER outsource_price,
    ADD COLUMN outsource_qc TINYINT NOT NULL DEFAULT 0 COMMENT ''收回检验 1是：收回后先检验，合格才计入工序进度'' AFTER outsource_days');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_wo_op' AND column_name = 'outsource'), 'SELECT 1',
'ALTER TABLE mes_wo_op
    ADD COLUMN outsource TINYINT NOT NULL DEFAULT 0 COMMENT ''委外工序 1是：发给加工商加工，排程按加工天数、不占用工作中心'' AFTER first_article,
    ADD COLUMN outsource_supplier_id BIGINT DEFAULT NULL COMMENT ''默认加工商'' AFTER outsource,
    ADD COLUMN outsource_price DECIMAL(18, 4) DEFAULT NULL COMMENT ''默认含税加工单价（元 / 合格品）'' AFTER outsource_supplier_id,
    ADD COLUMN outsource_days INT DEFAULT NULL COMMENT ''加工天数（发出到收回）'' AFTER outsource_price,
    ADD COLUMN outsource_qc TINYINT NOT NULL DEFAULT 0 COMMENT ''收回检验 1是：收回后先检验，合格才计入工序进度'' AFTER outsource_days,
    ADD COLUMN outsource_open_qty DECIMAL(18, 4) NOT NULL DEFAULT 0 COMMENT ''正在委外的数量（在加工商处 + 收回待检），与本厂报工共用上道工序的合格数'' AFTER outsource_qc');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_report' AND column_name = 'dispatch_id'), 'SELECT 1',
'ALTER TABLE mes_report
    ADD COLUMN dispatch_id BIGINT DEFAULT NULL COMMENT ''对应的派工，没有派工时为空'' AFTER hours,
    ADD COLUMN shift_id BIGINT DEFAULT NULL COMMENT ''班次，工作中心不分班次时为空'' AFTER dispatch_id,
    ADD COLUMN outsource_log_id BIGINT DEFAULT NULL COMMENT ''工序委外的收回记录'' AFTER shift_id,
    ADD COLUMN outsource_amount DECIMAL(18, 2) DEFAULT NULL COMMENT ''工序委外的含税加工费（合格数 × 含税单价），应付单（OP_OUTSOURCE）以本记录为来源'' AFTER outsource_log_id,
    ADD COLUMN outsource_tax DECIMAL(18, 2) DEFAULT NULL COMMENT ''其中税额'' AFTER outsource_amount,
    ADD COLUMN outsource_cost DECIMAL(18, 2) DEFAULT NULL COMMENT ''计入工单成本的加工费：不含税金额，小规模纳税人为含税金额'' AFTER outsource_tax,
    ADD INDEX idx_report_outsource (outsource_log_id)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_work_center' AND column_name = 'shift_ids'), 'SELECT 1',
'ALTER TABLE mes_work_center
    ADD COLUMN shift_ids VARCHAR(255) DEFAULT NULL COMMENT ''班次ID，逗号分隔，为空不分班次；有班次时每日工时为各班次工时之和'' AFTER work_days');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_mrp_run' AND column_name = 'bucket'), 'SELECT 1',
'ALTER TABLE mes_mrp_run
    ADD COLUMN bucket VARCHAR(8) NOT NULL DEFAULT ''NONE'' COMMENT ''时段 NONE合并计算 DAY按天 WEEK按周'' AFTER sources');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_mrp_result' AND column_name = 'late_qty'), 'SELECT 1',
'ALTER TABLE mes_mrp_result
    ADD COLUMN late_qty DECIMAL(18, 4) NOT NULL DEFAULT 0 COMMENT ''晚于需求到货、需要催交的在途（分时段运算），已抵扣净需求'' AFTER scheduled_qty,
    ADD COLUMN late_date DATE DEFAULT NULL COMMENT ''需催交的在途中最晚的预计到货日期'' AFTER late_qty,
    ADD COLUMN late_docs VARCHAR(255) DEFAULT NULL COMMENT ''需催交的采购订单号 / 工单号，逗号分隔'' AFTER late_date');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_material_plan' AND column_name = 'oqc_required'), 'SELECT 1',
'ALTER TABLE mes_material_plan
    ADD COLUMN oqc_required TINYINT NOT NULL DEFAULT 0 COMMENT ''出货需检验 1是：发货通知拣货后生成出货检验任务，合格才能出库'' AFTER fqc_required,
    ADD COLUMN backflush TINYINT NOT NULL DEFAULT 0 COMMENT ''1 倒冲：作为工单用料时不需要领料，完工入库时从倒冲仓库自动扣减'' AFTER oqc_required,
    ADD COLUMN backflush_warehouse_id BIGINT DEFAULT NULL COMMENT ''倒冲仓库（线边仓）'' AFTER backflush');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_inspection' AND column_name = 'outsource_log_id'), 'SELECT 1',
'ALTER TABLE mes_inspection
    ADD COLUMN outsource_log_id BIGINT DEFAULT NULL COMMENT ''工序委外的收回记录'' AFTER wo_op_id,
    ADD COLUMN pick_snapshot TEXT DEFAULT NULL COMMENT ''出货检验录入时该批次各库位的拣货数量（库位:数量，逗号分隔），与现在的拣货不一致时检验单失效'' AFTER batch_no,
    ADD COLUMN inspect_serials MEDIUMTEXT DEFAULT NULL COMMENT ''出货检验实际送检的序列号'' AFTER pick_snapshot,
    ADD COLUMN revoked_qty DECIMAL(18, 4) NOT NULL DEFAULT 0 COMMENT ''成品检验对应的报工已撤销的数量，不再用于完工入库'' AFTER inspect_qty,
    ADD COLUMN unfrozen_qty DECIMAL(18, 4) NOT NULL DEFAULT 0 COMMENT ''出货检验不合格、但没有冻结的数量（库存已被占用，或已不在拣货中）'' AFTER revoked_qty,
    ADD INDEX idx_inspection_wo (wo_id),
    ADD INDEX idx_inspection_source (source_no)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'qms_ncr' AND column_name = 'ticket_id'), 'SELECT 1',
'ALTER TABLE qms_ncr
    ADD COLUMN ticket_id BIGINT DEFAULT NULL COMMENT ''来源服务工单（客户投诉）'' AFTER done_time,
    ADD COLUMN ticket_no VARCHAR(32) DEFAULT NULL COMMENT ''来源服务工单号'' AFTER ticket_id,
    ADD INDEX idx_ncr_ticket (ticket_id)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'qms_capa' AND column_name = 'ticket_id'), 'SELECT 1',
'ALTER TABLE qms_capa
    ADD COLUMN ticket_id BIGINT DEFAULT NULL COMMENT ''来源服务工单（客户投诉）'' AFTER verify_time,
    ADD COLUMN ticket_no VARCHAR(32) DEFAULT NULL COMMENT ''来源服务工单号'' AFTER ticket_id,
    ADD INDEX idx_capa_ticket (ticket_id)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'fin_wo_cost' AND column_name = 'outsource_cost'), 'SELECT 1',
'ALTER TABLE fin_wo_cost
    ADD COLUMN outsource_cost DECIMAL(18, 2) NOT NULL DEFAULT 0 COMMENT ''本期工序委外加工费'' AFTER overhead_cost');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'fin_std_cost' AND column_name = 'outsource_cost'), 'SELECT 1',
'ALTER TABLE fin_std_cost
    ADD COLUMN outsource_cost DECIMAL(18, 6) NOT NULL DEFAULT 0 COMMENT ''单位工序委外加工费（不含税，小规模纳税人含税）'' AFTER overhead_cost');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

ALTER TABLE mes_inspection
    MODIFY COLUMN type VARCHAR(16) NOT NULL COMMENT '检验类型(字典 mes_qc_type) IQC来料 IPQC过程 FQC成品 FAI首件 OQC出货',
    MODIFY COLUMN result VARCHAR(16) DEFAULT NULL COMMENT '检验结论(字典 mes_qc_result) PASS合格 FAIL不合格 CONCESSION让步接收，待检为空',
    MODIFY COLUMN status VARCHAR(16) NOT NULL DEFAULT 'DRAFT' COMMENT '状态 PENDING待检（自动生成，还没有录入结果） DRAFT草稿 CONFIRMED已确认（不能修改删除）';
ALTER TABLE qms_inspection_plan
    MODIFY COLUMN insp_type VARCHAR(16) NOT NULL COMMENT '检验类型(字典 mes_qc_type) IQC来料 IPQC过程 FQC成品 FAI首件 OQC出货';
ALTER TABLE qms_ncr
    MODIFY COLUMN disposition VARCHAR(16) DEFAULT NULL COMMENT '主要处置(字典 qms_disposition) RETURN退货 REWORK返工 SCRAP报废 CONCESSION让步接收 SORT挑选，各种处置的数量见 qms_ncr_line',
    MODIFY COLUMN status VARCHAR(16) NOT NULL DEFAULT 'OPEN' COMMENT '状态(字典 qms_ncr_status) OPEN待评审 APPROVING审批中 SORTING待挑选 DONE已处置 CANCELLED已取消';
ALTER TABLE fin_std_cost
    MODIFY COLUMN unit_cost DECIMAL(18, 6) NOT NULL DEFAULT 0 COMMENT '单位标准成本 = 材料 + 人工 + 制造费用 + 委外加工费';

-- ---------------------------------------------------- 已有数据

-- 已有处理单按原处置方式补一条明细（已处置的为已执行；审批中的返工没有保存入库仓库，须拒绝或撤回后重新评审）
INSERT INTO qms_ncr_line (tenant_id, ncr_id, disposition, qty, rework_wo_id, executed, result_note, create_time, update_time)
SELECT n.tenant_id, n.id, n.disposition, n.qty, n.rework_wo_id, CASE WHEN n.status = 'DONE' THEN 1 ELSE 0 END, n.result_note, n.create_time, n.update_time
FROM qms_ncr n
WHERE n.disposition IS NOT NULL AND n.status IN ('DONE', 'APPROVING')
AND NOT EXISTS (SELECT 1 FROM qms_ncr_line x WHERE x.ncr_id = n.id);

-- 完工入库单记录之后退料已冲减的材料成本，原来都计入退料前最近的一张完工入库单，只在新增字段时回填
SET @added = (SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_wo_doc' AND column_name = 'returned_cost');
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_wo_doc' AND column_name = 'outsource_cost'), 'SELECT 1',
'ALTER TABLE mes_wo_doc
    ADD COLUMN outsource_cost DECIMAL(18, 2) DEFAULT NULL COMMENT ''完工入库的工序委外加工费'' AFTER overhead_cost,
    ADD COLUMN returned_cost DECIMAL(18, 2) DEFAULT NULL COMMENT ''完工入库单：之后退料已冲减的材料成本'' AFTER stock_cost_adjust,
    ADD COLUMN backflush_doc_id BIGINT DEFAULT NULL COMMENT ''倒冲领料：自动生成它的完工入库单，手工领料为空'' AFTER returned_cost');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

UPDATE mes_wo_doc d JOIN (
    SELECT f.id, SUM(-r.material_cost) AS amount
    FROM mes_wo_doc r
    JOIN mes_wo_doc f ON f.id = (SELECT MAX(x.id) FROM mes_wo_doc x WHERE x.wo_id = r.wo_id AND x.kind = 'FINISH' AND x.id < r.id)
    WHERE r.kind = 'RETURN' AND r.material_cost < 0
    GROUP BY f.id
) t ON t.id = d.id
SET d.returned_cost = t.amount
WHERE @added = 0;

-- ---------------------------------------------------- 字典、菜单、授权、内置审批流程

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, tag_color, sort, status, builtin, create_time, update_time)
SELECT 'qms_ncr_status', '待挑选', 'SORTING', 'cyan', 5, 1, 1, NOW(), NOW()
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'qms_ncr_status' AND dict_value = 'SORTING');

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
) g WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data x WHERE x.dict_type = g.dict_type AND x.dict_value = g.dict_value)
ORDER BY g.dict_type DESC, g.sort;

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, tag_color, sort, status, builtin, create_time, update_time)
SELECT 'fin_bill_source', '工序委外', 'OP_OUTSOURCE', 'orange', 20, 1, 1, NOW(), NOW()
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'fin_bill_source' AND dict_value = 'OP_OUTSOURCE');

INSERT INTO sys_dict_type (id, name, type, kind, status, remark, create_time, update_time)
SELECT 235, '派工状态', 'mes_dispatch_status', 'SYSTEM', 1, '工序派工任务的状态', NOW(), NOW()
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_type x WHERE x.type = 'mes_dispatch_status');

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, tag_color, sort, status, builtin, create_time, update_time)
SELECT g.* FROM (
    SELECT 'mes_dispatch_status' AS dict_type, '待完成' AS dict_label, 'PENDING' AS dict_value, 'processing' AS tag_color, 1 AS sort, 1 AS status, 1 AS builtin, NOW() AS create_time, NOW() AS update_time
    UNION ALL SELECT 'mes_dispatch_status' AS dict_type, '已完成' AS dict_label, 'DONE' AS dict_value, 'green' AS tag_color, 2 AS sort, 1 AS status, 1 AS builtin, NOW() AS create_time, NOW() AS update_time
    UNION ALL SELECT 'mes_dispatch_status' AS dict_type, '已取消' AS dict_label, 'CLOSED' AS dict_value, 'default' AS tag_color, 3 AS sort, 1 AS status, 1 AS builtin, NOW() AS create_time, NOW() AS update_time
) g WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data x WHERE x.dict_type = g.dict_type AND x.dict_value = g.dict_value)
ORDER BY g.dict_type DESC, g.sort;

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, tag_color, sort, status, builtin, create_time, update_time)
SELECT 'mes_qc_type', '出货检验', 'OQC', 'geekblue', 5, 1, 1, NOW(), NOW()
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'mes_qc_type' AND dict_value = 'OQC');

INSERT INTO sys_dict_type (id, name, type, kind, status, remark, create_time, update_time)
SELECT 236, '点检结果', 'mes_check_result', 'SYSTEM', 1, '设备点检的结果', NOW(), NOW()
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_type x WHERE x.type = 'mes_check_result');

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, tag_color, sort, status, builtin, create_time, update_time)
SELECT 'mes_check_result', '正常', 'NORMAL', 'green', 1, 1, 1, NOW(), NOW()
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data x WHERE x.dict_type = 'mes_check_result' AND x.dict_value = 'NORMAL');

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, tag_color, sort, status, builtin, create_time, update_time)
SELECT 'mes_check_result', '异常', 'ABNORMAL', 'red', 2, 1, 1, NOW(), NOW()
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data x WHERE x.dict_type = 'mes_check_result' AND x.dict_value = 'ABNORMAL');

INSERT INTO sys_menu (id, parent_id, name, type, path, component, perms, icon, sort, visible, status, create_time, update_time)
SELECT 1628, p.id, '撤销报工', 'F', NULL, NULL, 'mes:wo:reportRevoke', NULL, 9, 1, 1, NOW(), NOW()
FROM sys_menu p WHERE p.perms = 'mes:wo:list' AND p.type = 'C'
AND NOT EXISTS (SELECT 1 FROM sys_menu x WHERE x.id = 1628 OR x.perms = 'mes:wo:reportRevoke');

INSERT INTO sys_menu (id, parent_id, name, type, path, component, perms, icon, sort, visible, status, create_time, update_time)
SELECT 480, p.parent_id, '批次追溯', 'C', 'trace', 'qms/trace/index', 'qms:trace:list', 'NodeIndexOutlined', 3, 1, 1, NOW(), NOW()
FROM sys_menu p WHERE p.perms = 'qms:spc:list' AND p.type = 'C'
AND NOT EXISTS (SELECT 1 FROM sys_menu x WHERE x.id = 480 OR x.perms = 'qms:trace:list');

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

INSERT INTO sys_menu (id, parent_id, name, type, path, component, perms, icon, sort, visible, status, create_time, update_time)
SELECT 482, p.parent_id, '派工', 'C', 'dispatch', 'mes/dispatch/index', 'mes:dispatch:list', 'TeamOutlined', 6, 1, 1, NOW(), NOW()
FROM sys_menu p WHERE p.perms = 'mes:wo:list' AND p.type = 'C'
AND NOT EXISTS (SELECT 1 FROM sys_menu x WHERE x.id = 482 OR x.perms = 'mes:dispatch:list');

INSERT INTO sys_menu (id, parent_id, name, type, path, component, perms, icon, sort, visible, status, create_time, update_time)
SELECT 4820, p.id, '派工与改派', 'F', NULL, NULL, 'mes:dispatch:edit', NULL, 1, 1, 1, NOW(), NOW()
FROM sys_menu p WHERE p.perms = 'mes:dispatch:list'
AND NOT EXISTS (SELECT 1 FROM sys_menu x WHERE x.id = 4820 OR x.perms = 'mes:dispatch:edit');

INSERT INTO sys_menu (id, parent_id, name, type, path, component, perms, icon, sort, visible, status, create_time, update_time)
SELECT 483, p.parent_id, '我的任务', 'C', 'my-task', 'mes/dispatch/mine', 'mes:dispatch:mine', 'CarryOutOutlined', 7, 1, 1, NOW(), NOW()
FROM sys_menu p WHERE p.perms = 'mes:wo:list' AND p.type = 'C'
AND NOT EXISTS (SELECT 1 FROM sys_menu x WHERE x.id = 483 OR x.perms = 'mes:dispatch:mine');

INSERT INTO sys_menu (id, parent_id, name, type, path, component, perms, icon, sort, visible, status, create_time, update_time)
SELECT 484, p.parent_id, '设备点检', 'C', 'equipment-check', 'mes/equipmentCheck/index', 'mes:eqCheck:list', 'FileDoneOutlined', 6, 1, 1, NOW(), NOW()
FROM sys_menu p WHERE p.perms = 'mes:maintain:list' AND p.type = 'C'
AND NOT EXISTS (SELECT 1 FROM sys_menu x WHERE x.id = 484 OR x.perms = 'mes:eqCheck:list');

INSERT INTO sys_menu (id, parent_id, name, type, path, component, perms, icon, sort, visible, status, create_time, update_time)
SELECT 4840, p.id, '点检录入', 'F', NULL, NULL, 'mes:eqCheck:add', NULL, 1, 1, 1, NOW(), NOW()
FROM sys_menu p WHERE p.perms = 'mes:eqCheck:list'
AND NOT EXISTS (SELECT 1 FROM sys_menu x WHERE x.id = 4840 OR x.perms = 'mes:eqCheck:add');

INSERT INTO sys_menu (id, parent_id, name, type, path, component, perms, icon, sort, visible, status, create_time, update_time)
SELECT 4841, p.id, '点检项目设置', 'F', NULL, NULL, 'mes:eqCheck:setup', NULL, 2, 1, 1, NOW(), NOW()
FROM sys_menu p WHERE p.perms = 'mes:eqCheck:list'
AND NOT EXISTS (SELECT 1 FROM sys_menu x WHERE x.id = 4841 OR x.perms = 'mes:eqCheck:setup');

-- 已包含原有页面的套餐加入相应的新菜单
INSERT INTO sys_tenant_package_menu (package_id, menu_id)
SELECT DISTINCT p.package_id, n.id FROM sys_tenant_package_menu p
JOIN sys_menu b ON b.id = p.menu_id
JOIN sys_menu n ON (b.perms = 'mes:wo:report' AND n.perms = 'mes:wo:reportRevoke')
    OR (b.perms = 'qms:spc:list' AND n.perms = 'qms:trace:list')
    OR (b.perms = 'mes:wo:list' AND n.perms IN ('mes:opOutsource:list', 'mes:opOutsource:add', 'mes:opOutsource:move', 'mes:dispatch:list', 'mes:dispatch:edit', 'mes:dispatch:mine'))
    OR (b.perms = 'mes:maintain:list' AND n.perms IN ('mes:eqCheck:list', 'mes:eqCheck:add', 'mes:eqCheck:setup'))
WHERE NOT EXISTS (SELECT 1 FROM sys_tenant_package_menu x WHERE x.package_id = p.package_id AND x.menu_id = n.id);

-- 内置角色按职责授权：已有原有页面、按钮的角色加入相应的新菜单，租户管理员加入全部（平台管理员不需要授权）
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT r.id, n.id FROM sys_role r
JOIN sys_role_menu rm ON rm.role_id = r.id
JOIN sys_menu b ON b.id = rm.menu_id
JOIN sys_menu n ON (b.perms = 'mes:wo:report' AND n.perms = 'mes:wo:reportRevoke' AND (r.code = 'workshop' OR (r.code = 'admin' AND r.tenant_id <> 1)))
    OR (b.perms = 'qms:spc:list' AND n.perms = 'qms:trace:list' AND (r.code IN ('quality', 'gm', 'common') OR (r.code = 'admin' AND r.tenant_id <> 1)))
    OR (b.perms = 'mes:wo:list' AND (
        (n.perms IN ('mes:opOutsource:list', 'mes:eqCheck:list') AND r.code IN ('common', 'gm', 'planner', 'workshop'))
        OR (n.perms = 'mes:opOutsource:add' AND r.code = 'planner')
        OR (n.perms IN ('mes:opOutsource:move', 'mes:dispatch:edit') AND r.code IN ('planner', 'workshop'))
        OR (n.perms = 'mes:dispatch:list' AND r.code IN ('gm', 'planner', 'workshop'))
        OR (n.perms = 'mes:dispatch:mine' AND r.code IN ('common', 'workshop'))
        OR (n.perms IN ('mes:eqCheck:add', 'mes:eqCheck:setup') AND r.code = 'workshop')
        OR (n.perms IN ('mes:opOutsource:list', 'mes:opOutsource:add', 'mes:opOutsource:move', 'mes:dispatch:list', 'mes:dispatch:edit', 'mes:dispatch:mine', 'mes:eqCheck:list', 'mes:eqCheck:add', 'mes:eqCheck:setup') AND r.code = 'admin' AND r.tenant_id <> 1)))
WHERE NOT EXISTS (SELECT 1 FROM sys_role_menu x WHERE x.role_id = r.id AND x.menu_id = n.id);

INSERT INTO wf_model (tenant_id, model_key, name, category, sort, status, design_json, remark, create_time, update_time)
SELECT t.id, 'mes_op_outsource', '工序委外审批', 'PRODUCTION', 33, 1, '{"form": [], "flow": {"id": "start", "type": "START", "name": "发起人", "next": {"id": "leader", "type": "APPROVER", "name": "部门主管审批", "assignee": {"type": "DEPT_LEADER", "ids": [], "names": [], "level": 1}, "approveMode": "OR", "emptyAction": "TO_ADMIN", "next": null}}}', '内置流程（未发布）：部门主管审批。发布后工序委外单提交需审批，通过后才能发出；流程变量 amount（含税加工费）、totalQty、supplierName、orderNo', NOW(), NOW()
FROM sys_tenant t
WHERE NOT EXISTS (SELECT 1 FROM wf_model x WHERE x.tenant_id = t.id AND x.model_key = 'mes_op_outsource');
