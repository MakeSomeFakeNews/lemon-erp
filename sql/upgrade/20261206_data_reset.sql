-- 账套初始化（issue #144）：系统管理下清空当前租户的业务数据（可连同基础资料），只有管理员（角色编码 admin）能执行。
-- 只新增菜单和授权，没有表结构变化；可重复执行
SET NAMES utf8mb4;

INSERT INTO sys_menu (id, parent_id, name, type, path, component, perms, icon, sort, visible, status, create_time, update_time)
SELECT g.id, g.parent_id, g.name, g.type, g.path, g.component, g.perms, g.icon, g.sort, 1, 1, NOW(), NOW()
FROM (SELECT 429 AS id, 1 AS parent_id, '账套初始化' AS name, 'C' AS type, 'data-reset' AS path,
             'system/data-reset/index' AS component, 'sys:dataReset:list' AS perms, 'ClearOutlined' AS icon, 15 AS sort
      UNION ALL SELECT 4290, 429, '执行初始化', 'F', NULL, NULL, 'sys:dataReset:execute', NULL, 1) g
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.id = g.id);

-- 套餐：包含用户管理（100）的加入账套初始化
INSERT INTO sys_tenant_package_menu (package_id, menu_id)
SELECT p.package_id, g.menu_id
FROM (SELECT DISTINCT package_id FROM sys_tenant_package_menu WHERE menu_id = 100) p
JOIN (SELECT 429 AS menu_id UNION ALL SELECT 4290) g ON 1 = 1
WHERE NOT EXISTS (SELECT 1 FROM sys_tenant_package_menu x WHERE x.package_id = p.package_id AND x.menu_id = g.menu_id);

-- 其他租户的管理员（菜单与套餐一致）：有用户管理的加入账套初始化；超级管理员拥有全部菜单，不需要授权，也不授给其他内置角色
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.id, g.menu_id
FROM sys_role r
JOIN (SELECT 429 AS menu_id UNION ALL SELECT 4290) g ON 1 = 1
WHERE r.code = 'admin' AND r.tenant_id <> 1
  AND EXISTS (SELECT 1 FROM sys_role_menu y WHERE y.role_id = r.id AND y.menu_id = 100)
  AND NOT EXISTS (SELECT 1 FROM sys_role_menu x WHERE x.role_id = r.id AND x.menu_id = g.menu_id);
