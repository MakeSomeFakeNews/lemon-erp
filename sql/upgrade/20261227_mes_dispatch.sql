-- 派工：工序任务派给人员、班组或设备，报工关联派工，字典、菜单。可重复执行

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

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_report' AND column_name = 'dispatch_id'),
    'SELECT 1', 'ALTER TABLE mes_report ADD COLUMN dispatch_id BIGINT DEFAULT NULL COMMENT ''对应的派工，没有派工时为空'' AFTER hours');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

INSERT INTO sys_dict_type (id, name, type, kind, status, remark, create_time, update_time)
SELECT 235, '派工状态', 'mes_dispatch_status', 'SYSTEM', 1, '工序派工任务的状态', NOW(), NOW()
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_type x WHERE x.type = 'mes_dispatch_status');

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, tag_color, sort, status, builtin, create_time, update_time)
SELECT g.* FROM (
    SELECT 'mes_dispatch_status' AS dict_type, '待完成' AS dict_label, 'PENDING' AS dict_value, 'processing' AS tag_color, 1 AS sort, 1 AS status, 1 AS builtin, NOW() AS create_time, NOW() AS update_time
    UNION ALL SELECT 'mes_dispatch_status' AS dict_type, '已完成' AS dict_label, 'DONE' AS dict_value, 'green' AS tag_color, 2 AS sort, 1 AS status, 1 AS builtin, NOW() AS create_time, NOW() AS update_time
    UNION ALL SELECT 'mes_dispatch_status' AS dict_type, '已取消' AS dict_label, 'CLOSED' AS dict_value, 'default' AS tag_color, 3 AS sort, 1 AS status, 1 AS builtin, NOW() AS create_time, NOW() AS update_time
) g WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data x WHERE x.dict_type = g.dict_type AND x.dict_value = g.dict_value);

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

-- 包含「生产工单」的套餐加入
INSERT INTO sys_tenant_package_menu (package_id, menu_id)
SELECT p.package_id, n.id FROM sys_tenant_package_menu p
JOIN sys_menu b ON b.id = p.menu_id AND b.perms = 'mes:wo:list'
JOIN sys_menu n ON n.perms IN ('mes:dispatch:list', 'mes:dispatch:edit', 'mes:dispatch:mine')
WHERE NOT EXISTS (SELECT 1 FROM sys_tenant_package_menu x WHERE x.package_id = p.package_id AND x.menu_id = n.id);

-- 授权：能查看生产工单的内置角色，按职责分配
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.id, n.id FROM sys_role r
JOIN sys_role_menu rm ON rm.role_id = r.id
JOIN sys_menu b ON b.id = rm.menu_id AND b.perms = 'mes:wo:list'
JOIN sys_menu n ON (n.perms = 'mes:dispatch:list' AND r.code IN ('gm', 'planner', 'workshop'))
    OR (n.perms = 'mes:dispatch:edit' AND r.code IN ('planner', 'workshop'))
    OR (n.perms = 'mes:dispatch:mine' AND r.code IN ('common', 'workshop'))
    OR (n.perms IN ('mes:dispatch:list', 'mes:dispatch:edit', 'mes:dispatch:mine') AND r.code = 'admin' AND r.tenant_id <> 1)
WHERE NOT EXISTS (SELECT 1 FROM sys_role_menu x WHERE x.role_id = r.id AND x.menu_id = n.id);
