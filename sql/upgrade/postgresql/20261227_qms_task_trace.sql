-- 自动生成检验任务（检验单增加待检状态，待检时没有检验结论）；批次追溯页面。

ALTER TABLE mes_inspection ALTER COLUMN result DROP NOT NULL;
COMMENT ON COLUMN mes_inspection.result IS '检验结论(字典 mes_qc_result) PASS合格 FAIL不合格 CONCESSION让步接收，待检为空';
COMMENT ON COLUMN mes_inspection.status IS '状态 PENDING待检（自动生成，还没有录入结果） DRAFT草稿 CONFIRMED已确认（不能修改删除）';
CREATE INDEX IF NOT EXISTS mes_inspection_idx_inspection_wo ON mes_inspection (wo_id);
CREATE INDEX IF NOT EXISTS mes_inspection_idx_inspection_source ON mes_inspection (source_no);

INSERT INTO sys_menu (id, parent_id, name, type, path, component, perms, icon, sort, visible, status, create_time, update_time)
SELECT 480, p.parent_id, '批次追溯', 'C', 'trace', 'qms/trace/index', 'qms:trace:list', 'NodeIndexOutlined', 3, 1, 1, NOW(), NOW()
FROM sys_menu p WHERE p.perms = 'qms:spc:list' AND p.type = 'C'
AND NOT EXISTS (SELECT 1 FROM sys_menu x WHERE x.id = 480 OR x.perms = 'qms:trace:list');

-- 包含「SPC 控制图」的套餐加入
INSERT INTO sys_tenant_package_menu (package_id, menu_id)
SELECT p.package_id, n.id FROM sys_tenant_package_menu p
JOIN sys_menu b ON b.id = p.menu_id AND b.perms = 'qms:spc:list'
JOIN sys_menu n ON n.perms = 'qms:trace:list'
WHERE NOT EXISTS (SELECT 1 FROM sys_tenant_package_menu x WHERE x.package_id = p.package_id AND x.menu_id = n.id);

-- 有「SPC 控制图」的质量工程师、总经理、普通用户和租户管理员授权
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.id, n.id FROM sys_role r
JOIN sys_role_menu rm ON rm.role_id = r.id
JOIN sys_menu b ON b.id = rm.menu_id AND b.perms = 'qms:spc:list'
JOIN sys_menu n ON n.perms = 'qms:trace:list'
WHERE (r.code IN ('quality', 'gm', 'common') OR (r.code = 'admin' AND r.tenant_id <> 1))
AND NOT EXISTS (SELECT 1 FROM sys_role_menu x WHERE x.role_id = r.id AND x.menu_id = n.id);
