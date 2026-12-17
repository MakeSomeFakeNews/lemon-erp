-- 往来对账核对备注（#177）；已有对账快照保持不变
SET NAMES utf8mb4;
CREATE TABLE IF NOT EXISTS fin_ledger_note (
    id          BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id   BIGINT NOT NULL DEFAULT 1 COMMENT '租户ID',
    kind        VARCHAR(8) NOT NULL COMMENT '对账方向 AR / AP',
    doc_type    VARCHAR(16) NOT NULL COMMENT '流水类型',
    doc_id      BIGINT NOT NULL COMMENT '原单ID',
    content     VARCHAR(500) NOT NULL COMMENT '核对备注',
    external    TINYINT NOT NULL DEFAULT 0 COMMENT '允许对外展示',
    revision    INT NOT NULL DEFAULT 1 COMMENT '并发修改版本',
    update_time DATETIME NOT NULL COMMENT '修改时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ledger_note (doc_type, doc_id, kind, tenant_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '往来对账单逐笔备注';

SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'fin_supplier_statement_line' AND column_name = 'reconcile_note'),
    'SELECT 1', 'ALTER TABLE fin_supplier_statement_line ADD COLUMN reconcile_note VARCHAR(500)          DEFAULT NULL COMMENT ''对外核对备注快照'' AFTER statement_id');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'fin_customer_statement_line' AND column_name = 'remark' AND character_maximum_length < 800),
    'ALTER TABLE fin_customer_statement_line MODIFY COLUMN remark VARCHAR(800) DEFAULT NULL COMMENT ''备注''', 'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

INSERT INTO sys_menu (id, parent_id, name, type, path, component, perms, icon, sort, visible, status, create_time, update_time)
SELECT 3480, 348, '编辑核对备注', 'F', NULL, NULL, 'fin:partnerStatement:note', NULL, 1, 1, 1, NOW(), NOW()
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 3480 OR perms = 'fin:partnerStatement:note');

INSERT INTO sys_tenant_package_menu (package_id, menu_id)
SELECT p.package_id, m.id FROM sys_tenant_package_menu p JOIN sys_menu m ON m.parent_id = p.menu_id
WHERE m.perms = 'fin:partnerStatement:note'
AND NOT EXISTS (SELECT 1 FROM sys_tenant_package_menu x WHERE x.package_id = p.package_id AND x.menu_id = m.id);

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id FROM sys_role r JOIN sys_role_menu p ON p.role_id = r.id
JOIN sys_menu m ON m.parent_id = p.menu_id
WHERE m.perms = 'fin:partnerStatement:note' AND (r.code IN ('accountant', 'cashier') OR (r.code = 'admin' AND r.tenant_id <> 1))
AND (r.tenant_id = 1 OR EXISTS (SELECT 1 FROM sys_tenant t WHERE t.id = r.tenant_id AND
    (t.package_id IS NULL OR EXISTS (SELECT 1 FROM sys_tenant_package_menu pm WHERE pm.package_id = t.package_id AND pm.menu_id = m.id))))
AND NOT EXISTS (SELECT 1 FROM sys_role_menu x WHERE x.role_id = r.id AND x.menu_id = m.id);
