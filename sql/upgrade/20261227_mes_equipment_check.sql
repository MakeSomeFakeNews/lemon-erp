-- 设备点检：点检项目、点检记录，字典、菜单。可重复执行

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

-- 包含「设备维护」的套餐加入
INSERT INTO sys_tenant_package_menu (package_id, menu_id)
SELECT p.package_id, n.id FROM sys_tenant_package_menu p
JOIN sys_menu b ON b.id = p.menu_id AND b.perms = 'mes:maintain:list'
JOIN sys_menu n ON n.perms IN ('mes:eqCheck:list', 'mes:eqCheck:add', 'mes:eqCheck:setup')
WHERE NOT EXISTS (SELECT 1 FROM sys_tenant_package_menu x WHERE x.package_id = p.package_id AND x.menu_id = n.id);

-- 授权：能查看生产工单的内置角色，按职责分配
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.id, n.id FROM sys_role r
JOIN sys_role_menu rm ON rm.role_id = r.id
JOIN sys_menu b ON b.id = rm.menu_id AND b.perms = 'mes:wo:list'
JOIN sys_menu n ON (n.perms = 'mes:eqCheck:list' AND r.code IN ('common', 'gm', 'planner', 'workshop'))
    OR (n.perms IN ('mes:eqCheck:add', 'mes:eqCheck:setup') AND r.code = 'workshop')
    OR (n.perms IN ('mes:eqCheck:list', 'mes:eqCheck:add', 'mes:eqCheck:setup') AND r.code = 'admin' AND r.tenant_id <> 1)
WHERE NOT EXISTS (SELECT 1 FROM sys_role_menu x WHERE x.role_id = r.id AND x.menu_id = n.id);
