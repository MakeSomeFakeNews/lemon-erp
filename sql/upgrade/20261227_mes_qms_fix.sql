-- 不合格品按数量拆成多种处置、录入挑选结果、原工单内返工（处置明细 qms_ncr_line）；新增「撤销报工」按钮权限。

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

ALTER TABLE qms_ncr
    MODIFY COLUMN disposition VARCHAR(16) DEFAULT NULL COMMENT '主要处置(字典 qms_disposition) RETURN退货 REWORK返工 SCRAP报废 CONCESSION让步接收 SORT挑选，各种处置的数量见 qms_ncr_line',
    MODIFY COLUMN status VARCHAR(16) NOT NULL DEFAULT 'OPEN' COMMENT '状态(字典 qms_ncr_status) OPEN待评审 APPROVING审批中 SORTING待挑选 DONE已处置 CANCELLED已取消';

-- 已有处理单按原处置方式补一条明细（已处置的为已执行；审批中的返工没有保存入库仓库，须拒绝或撤回后重新评审）
INSERT INTO qms_ncr_line (tenant_id, ncr_id, disposition, qty, rework_wo_id, executed, result_note, create_time, update_time)
SELECT n.tenant_id, n.id, n.disposition, n.qty, n.rework_wo_id, CASE WHEN n.status = 'DONE' THEN 1 ELSE 0 END, n.result_note, n.create_time, n.update_time
FROM qms_ncr n
WHERE n.disposition IS NOT NULL AND n.status IN ('DONE', 'APPROVING')
AND NOT EXISTS (SELECT 1 FROM qms_ncr_line x WHERE x.ncr_id = n.id);

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, tag_color, sort, status, builtin, create_time, update_time)
SELECT 'qms_ncr_status', '待挑选', 'SORTING', 'cyan', 5, 1, 1, NOW(), NOW()
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'qms_ncr_status' AND dict_value = 'SORTING');

INSERT INTO sys_menu (id, parent_id, name, type, path, component, perms, icon, sort, visible, status, create_time, update_time)
SELECT 1628, p.id, '撤销报工', 'F', NULL, NULL, 'mes:wo:reportRevoke', NULL, 9, 1, 1, NOW(), NOW()
FROM sys_menu p WHERE p.perms = 'mes:wo:list' AND p.type = 'C'
AND NOT EXISTS (SELECT 1 FROM sys_menu x WHERE x.id = 1628 OR x.perms = 'mes:wo:reportRevoke');

-- 包含「报工」的套餐加入
INSERT INTO sys_tenant_package_menu (package_id, menu_id)
SELECT p.package_id, n.id FROM sys_tenant_package_menu p
JOIN sys_menu b ON b.id = p.menu_id AND b.perms = 'mes:wo:report'
JOIN sys_menu n ON n.perms = 'mes:wo:reportRevoke'
WHERE NOT EXISTS (SELECT 1 FROM sys_tenant_package_menu x WHERE x.package_id = p.package_id AND x.menu_id = n.id);

-- 有「报工」权限的车间主管、租户管理员授权（平台管理员不需要），其他角色由管理员按需勾选
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.id, n.id FROM sys_role r
JOIN sys_role_menu rm ON rm.role_id = r.id
JOIN sys_menu b ON b.id = rm.menu_id AND b.perms = 'mes:wo:report'
JOIN sys_menu n ON n.perms = 'mes:wo:reportRevoke'
WHERE (r.code = 'workshop' OR (r.code = 'admin' AND r.tenant_id <> 1))
AND NOT EXISTS (SELECT 1 FROM sys_role_menu x WHERE x.role_id = r.id AND x.menu_id = n.id);
