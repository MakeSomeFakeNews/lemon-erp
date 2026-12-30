-- ====================================================
-- 单据备注与待处理事项、员工附件独立权限（issue #160）。可重复执行，与其他脚本没有依赖
-- 1. 附件备注：sys_attachment 增加 remark（如证件有效期、合同签订日期），已有附件为空
-- 2. 新表 scm_doc_note（单据备注与待处理事项）、scm_doc_note_log（事项处理记录）
-- 3. 员工附件的按钮权限「员工附件查看」hr:employee:attachment、「员工附件管理」hr:employee:attachmentEdit（员工档案下）：
--    包含员工档案的套餐加入；人事专员、其他租户有员工档案的管理员加入。升级后其他角色（如普通用户、总经理）不再能查看员工附件，
--    需要时在「角色管理」中勾选
-- 4. 菜单「待处理事项」（供应链 → 往来单位，scm:docIssue:list），按钮「追加备注」scm:docNote:add、「处理事项」scm:docIssue:handle：
--    包含「客户」或「供应商」页面的套餐加入；有其中之一的角色加入菜单，采购员、销售员、仓库管理员、销售经理和其他租户的管理员加入按钮
-- 5. 字典：事项类型 scm_doc_issue_type（业务字典，平台和各租户各一份，暂缓发货为内置取值）、事项状态 scm_doc_issue_status、
--    事项处理动作 scm_doc_issue_action（系统字典）
-- 业务参数「暂缓发货控制」（scm.holdShipment.control）默认「提示」，不需要初始化数据。
-- 升级后清空「用户权限」「字典数据」缓存（login:perms:*、dict:*）
-- ====================================================
SET NAMES utf8mb4;

-- ---------------------------------------------------- 1. 附件备注

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_attachment' AND COLUMN_NAME = 'remark');
SET @s = IF(@c = 0, 'ALTER TABLE sys_attachment ADD COLUMN remark VARCHAR(255) DEFAULT NULL COMMENT ''备注（如证件有效期、合同签订日期）'' AFTER storage_path', 'SELECT 1');
PREPARE stmt FROM @s;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ---------------------------------------------------- 2. 单据备注与待处理事项

CREATE TABLE IF NOT EXISTS scm_doc_note (
    id          BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id   BIGINT        NOT NULL DEFAULT 1 COMMENT '租户ID',
    biz_type    VARCHAR(32)   NOT NULL COMMENT '业务类型 scm_customer客户 scm_quotation销售报价 scm_sales销售订单 scm_delivery发货通知 scm_salesOut销售出库 scm_salesReturn销售退货 scm_purchase采购订单 scm_purchaseIn采购入库 scm_purchaseReturn采购退货',
    biz_id      BIGINT        NOT NULL COMMENT '单据 / 客户ID',
    doc_no      VARCHAR(32)   NOT NULL COMMENT '单据号快照（客户为客户编码）',
    customer_id BIGINT                 DEFAULT NULL COMMENT '客户（销售类单据、客户本身）',
    supplier_id BIGINT                 DEFAULT NULL COMMENT '供应商（采购类单据）',
    order_id    BIGINT                 DEFAULT NULL COMMENT '关联订单：订单本身、出入库单 / 发货通知的来源订单、已转订单的报价（暂缓发货按订单控制）',
    line_id     BIGINT                 DEFAULT NULL COMMENT '关联的明细行，为空表示整张单据',
    material_id BIGINT                 DEFAULT NULL COMMENT '关联的商品（明细行的物料）',
    content     VARCHAR(1000) NOT NULL COMMENT '备注内容',
    issue_type  VARCHAR(32)            DEFAULT NULL COMMENT '事项类型(业务字典 scm_doc_issue_type)，为空表示普通备注',
    status      VARCHAR(16)            DEFAULT NULL COMMENT '事项状态(字典 scm_doc_issue_status) OPEN待处理 PROCESSING处理中 DONE已完成 CANCELLED已取消，普通备注为空',
    assignee_id BIGINT                 DEFAULT NULL COMMENT '事项负责人',
    finish_time DATETIME               DEFAULT NULL COMMENT '完成 / 取消时间',
    doc_dept_id BIGINT                 DEFAULT NULL COMMENT '单据的制单部门（备注按单据的数据权限查看；客户本身的事项为登记人部门）',
    doc_user_id BIGINT                 DEFAULT NULL COMMENT '单据的制单人（数据权限；客户本身的事项为登记人）',
    create_by   BIGINT                 DEFAULT NULL COMMENT '登记人',
    create_time DATETIME               DEFAULT NULL COMMENT '登记时间',
    update_time DATETIME               DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_doc_note_biz (biz_type, biz_id),
    KEY idx_doc_note_customer (customer_id, status),
    KEY idx_doc_note_supplier (supplier_id),
    KEY idx_doc_note_order (order_id),
    KEY idx_doc_note_doc_no (doc_no),
    KEY idx_doc_note_assignee (assignee_id, status),
    KEY idx_doc_note_creator (create_by, status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '单据备注与待处理事项';

CREATE TABLE IF NOT EXISTS scm_doc_note_log (
    id          BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id   BIGINT        NOT NULL DEFAULT 1 COMMENT '租户ID',
    note_id     BIGINT        NOT NULL COMMENT '待处理事项（scm_doc_note）',
    action      VARCHAR(16)   NOT NULL COMMENT '动作(字典 scm_doc_issue_action) CREATE登记 ASSIGN指派 PROCESS处理 FINISH完成 CANCEL取消 REOPEN重新打开',
    content     VARCHAR(1000)          DEFAULT NULL COMMENT '处理说明',
    user_id     BIGINT                 DEFAULT NULL COMMENT '操作人',
    assignee_id BIGINT                 DEFAULT NULL COMMENT '指派的负责人',
    create_time DATETIME               DEFAULT NULL COMMENT '操作时间',
    update_time DATETIME               DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_doc_note_log (note_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '待处理事项的处理记录';

-- ---------------------------------------------------- 3. 员工附件的按钮权限

INSERT INTO sys_menu (id, parent_id, name, type, path, component, perms, icon, sort, visible, status, create_time, update_time)
SELECT g.id, g.parent_id, g.name, 'F', NULL, NULL, g.perms, NULL, g.sort, 1, 1, NOW(), NOW()
FROM (
    SELECT 2004 AS id, 200 AS parent_id, '员工附件查看' AS name, 'hr:employee:attachment' AS perms, 5 AS sort
    UNION ALL SELECT 2005, 200, '员工附件管理', 'hr:employee:attachmentEdit', 6
) g
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.id = g.id);

-- 套餐：包含员工档案（200）的套餐加入
INSERT INTO sys_tenant_package_menu (package_id, menu_id)
SELECT p.package_id, g.menu_id
FROM (SELECT DISTINCT package_id FROM sys_tenant_package_menu WHERE menu_id = 200) p
JOIN (SELECT 2004 AS menu_id UNION ALL SELECT 2005) g ON 1 = 1
WHERE NOT EXISTS (SELECT 1 FROM sys_tenant_package_menu x WHERE x.package_id = p.package_id AND x.menu_id = g.menu_id);

-- 人事专员、其他租户的管理员：有员工档案的加入（非平台租户以套餐为上限）
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.id, g.menu_id
FROM sys_role r
JOIN (SELECT 2004 AS menu_id UNION ALL SELECT 2005) g ON 1 = 1
WHERE (r.code = 'hr' OR (r.code = 'admin' AND r.tenant_id <> 1))
  AND EXISTS (SELECT 1 FROM sys_role_menu y WHERE y.role_id = r.id AND y.menu_id = 200)
  AND (r.tenant_id = 1
       OR EXISTS (SELECT 1 FROM sys_tenant t WHERE t.id = r.tenant_id AND t.package_id IS NULL)
       OR EXISTS (SELECT 1 FROM sys_tenant t JOIN sys_tenant_package_menu pm ON pm.package_id = t.package_id
                  WHERE t.id = r.tenant_id AND pm.menu_id = g.menu_id))
  AND NOT EXISTS (SELECT 1 FROM sys_role_menu x WHERE x.role_id = r.id AND x.menu_id = g.menu_id);

-- ---------------------------------------------------- 4. 菜单「待处理事项」

INSERT INTO sys_menu (id, parent_id, name, type, path, component, perms, icon, sort, visible, status, create_time, update_time)
SELECT g.id, g.parent_id, g.name, g.type, g.path, g.component, g.perms, g.icon, g.sort, 1, 1, NOW(), NOW()
FROM (
    SELECT 438 AS id, 903 AS parent_id, '待处理事项' AS name, 'C' AS type, 'doc-issue' AS path, 'scm/docIssue/index' AS component,
           'scm:docIssue:list' AS perms, 'AlertOutlined' AS icon, 9 AS sort
    UNION ALL SELECT 4380, 438, '追加备注', 'F', NULL, NULL, 'scm:docNote:add', NULL, 1
    UNION ALL SELECT 4381, 438, '处理事项', 'F', NULL, NULL, 'scm:docIssue:handle', NULL, 2
) g
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.id = g.id);

-- 套餐：包含「供应商」（147）或「客户」（149）页面的套餐加入
INSERT INTO sys_tenant_package_menu (package_id, menu_id)
SELECT p.package_id, g.menu_id
FROM (SELECT DISTINCT package_id FROM sys_tenant_package_menu WHERE menu_id IN (147, 149)) p
JOIN (SELECT 438 AS menu_id UNION ALL SELECT 4380 UNION ALL SELECT 4381) g ON 1 = 1
WHERE NOT EXISTS (SELECT 1 FROM sys_tenant_package_menu x WHERE x.package_id = p.package_id AND x.menu_id = g.menu_id);

-- 有「供应商」或「客户」页面的角色（平台超级管理员拥有全部权限，不需要授权）加入菜单；工作表用普通表，用完删除
DROP TABLE IF EXISTS tmp_doc_issue_role;
CREATE TABLE tmp_doc_issue_role AS
SELECT DISTINCT r.id
FROM sys_role r
JOIN sys_role_menu y ON y.role_id = r.id AND y.menu_id IN (147, 149)
WHERE NOT (r.code = 'admin' AND r.tenant_id = 1)
  AND NOT EXISTS (SELECT 1 FROM sys_role_menu x WHERE x.role_id = r.id AND x.menu_id = 438);

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT t.id, 438 FROM tmp_doc_issue_role t;

DROP TABLE IF EXISTS tmp_doc_issue_role;

-- 采购员、销售员、仓库管理员、销售经理、其他租户的管理员：追加备注、处理事项
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.id, g.menu_id
FROM sys_role r
JOIN (SELECT 4380 AS menu_id UNION ALL SELECT 4381) g ON 1 = 1
WHERE (r.code IN ('purchaser', 'sales', 'warehouse', 'sales_mgr') OR (r.code = 'admin' AND r.tenant_id <> 1))
  AND EXISTS (SELECT 1 FROM sys_role_menu y WHERE y.role_id = r.id AND y.menu_id = 438)
  AND NOT EXISTS (SELECT 1 FROM sys_role_menu x WHERE x.role_id = r.id AND x.menu_id = g.menu_id);

-- ---------------------------------------------------- 5. 字典

INSERT INTO sys_dict_type (id, name, type, kind, status, remark, create_time, update_time)
SELECT g.id, g.name, g.type, g.kind, 1, g.remark, NOW(), NOW()
FROM (
    SELECT 224 AS id, '事项类型' AS name, 'scm_doc_issue_type' AS type, 'BUSINESS' AS kind,
           '单据备注标记的待处理事项类型；暂缓发货（内置）按业务参数提示或禁止销售出库' AS remark
    UNION ALL SELECT 225, '事项状态', 'scm_doc_issue_status', 'SYSTEM', '待处理事项的状态：待处理、处理中、已完成、已取消'
    UNION ALL SELECT 226, '事项处理动作', 'scm_doc_issue_action', 'SYSTEM', '待处理事项处理记录的动作'
) g
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_type t WHERE t.type = g.type OR t.id = g.id);

-- 编号已被占用时不指定 ID
INSERT INTO sys_dict_type (name, type, kind, status, remark, create_time, update_time)
SELECT g.name, g.type, g.kind, 1, g.remark, NOW(), NOW()
FROM (
    SELECT '事项类型' AS name, 'scm_doc_issue_type' AS type, 'BUSINESS' AS kind,
           '单据备注标记的待处理事项类型；暂缓发货（内置）按业务参数提示或禁止销售出库' AS remark
    UNION ALL SELECT '事项状态', 'scm_doc_issue_status', 'SYSTEM', '待处理事项的状态：待处理、处理中、已完成、已取消'
    UNION ALL SELECT '事项处理动作', 'scm_doc_issue_action', 'SYSTEM', '待处理事项处理记录的动作'
) g
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_type t WHERE t.type = g.type);

-- 系统字典（平台一份）
INSERT INTO sys_dict_data (tenant_id, dict_type, dict_label, dict_value, tag_color, sort, status, builtin, create_time, update_time)
SELECT 1, g.dict_type, g.dict_label, g.dict_value, g.tag_color, g.sort, 1, 1, NOW(), NOW()
FROM (
    SELECT 'scm_doc_issue_status' AS dict_type, '待处理' AS dict_label, 'OPEN' AS dict_value, 'orange' AS tag_color, 1 AS sort
    UNION ALL SELECT 'scm_doc_issue_status', '处理中', 'PROCESSING', 'blue', 2
    UNION ALL SELECT 'scm_doc_issue_status', '已完成', 'DONE', 'green', 3
    UNION ALL SELECT 'scm_doc_issue_status', '已取消', 'CANCELLED', 'default', 4
    UNION ALL SELECT 'scm_doc_issue_action', '登记', 'CREATE', 'default', 1
    UNION ALL SELECT 'scm_doc_issue_action', '指派', 'ASSIGN', 'cyan', 2
    UNION ALL SELECT 'scm_doc_issue_action', '处理', 'PROCESS', 'blue', 3
    UNION ALL SELECT 'scm_doc_issue_action', '完成', 'FINISH', 'green', 4
    UNION ALL SELECT 'scm_doc_issue_action', '取消', 'CANCEL', 'default', 5
    UNION ALL SELECT 'scm_doc_issue_action', '重新打开', 'REOPEN', 'orange', 6
) g
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data x WHERE x.dict_type = g.dict_type AND x.dict_value = g.dict_value AND x.tenant_id = 1);

-- 业务字典：平台和已有租户各一份，暂缓发货为内置取值（程序据此控制销售出库）
INSERT INTO sys_dict_data (tenant_id, dict_type, dict_label, dict_value, tag_color, sort, status, builtin, create_time, update_time)
SELECT t.id, 'scm_doc_issue_type', d.dict_label, d.dict_value, d.tag_color, d.sort, 1, d.builtin, NOW(), NOW()
FROM (SELECT 1 AS id UNION SELECT id FROM sys_tenant) t
JOIN (
    SELECT '暂缓发货' AS dict_label, 'HOLD_SHIPMENT' AS dict_value, 'red' AS tag_color, 1 AS sort, 1 AS builtin
    UNION ALL SELECT '待维修', 'REPAIR', 'orange', 2, 0
    UNION ALL SELECT '待补发', 'RESEND', 'blue', 3, 0
    UNION ALL SELECT '质量问题', 'QUALITY', 'volcano', 4, 0
    UNION ALL SELECT '下次勿发', 'AVOID', 'purple', 5, 0
    UNION ALL SELECT '其他', 'OTHER', 'default', 9, 0
) d ON 1 = 1
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data x WHERE x.tenant_id = t.id AND x.dict_type = 'scm_doc_issue_type' AND x.dict_value = d.dict_value);
