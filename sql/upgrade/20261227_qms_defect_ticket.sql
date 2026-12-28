-- 检验单不良明细（一张检验单记录多种不良）；不合格品处理单、纠正预防单关联来源服务工单（客户投诉）。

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

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'qms_ncr' AND column_name = 'ticket_id'),
    'SELECT 1', 'ALTER TABLE qms_ncr ADD COLUMN ticket_id BIGINT DEFAULT NULL COMMENT ''来源服务工单（客户投诉）'' AFTER done_time, ADD COLUMN ticket_no VARCHAR(32) DEFAULT NULL COMMENT ''来源服务工单号'' AFTER ticket_id');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'qms_ncr' AND index_name = 'idx_ncr_ticket'),
    'SELECT 1', 'ALTER TABLE qms_ncr ADD INDEX idx_ncr_ticket (ticket_id)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'qms_capa' AND column_name = 'ticket_id'),
    'SELECT 1', 'ALTER TABLE qms_capa ADD COLUMN ticket_id BIGINT DEFAULT NULL COMMENT ''来源服务工单（客户投诉）'' AFTER verify_time, ADD COLUMN ticket_no VARCHAR(32) DEFAULT NULL COMMENT ''来源服务工单号'' AFTER ticket_id');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'qms_capa' AND index_name = 'idx_capa_ticket'),
    'SELECT 1', 'ALTER TABLE qms_capa ADD INDEX idx_capa_ticket (ticket_id)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
