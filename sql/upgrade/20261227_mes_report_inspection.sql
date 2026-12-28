-- 报工与成品检验单按数量对应（多对多，新表 mes_report_inspection）。
-- 执行过早期开发版 20261227_mes_report_fqc.sql 的库，把 mes_report.fqc_inspection_id 换算为数量对应后删除该列。可重复执行

CREATE TABLE IF NOT EXISTS mes_report_inspection (
    id                   BIGINT         NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id            BIGINT         NOT NULL DEFAULT 1 COMMENT '租户ID',
    wo_id                BIGINT         NOT NULL COMMENT '工单',
    report_id            BIGINT         NOT NULL COMMENT '末道工序的报工',
    inspection_id        BIGINT         NOT NULL COMMENT '检验这部分数量的成品检验单',
    source_inspection_id BIGINT                  DEFAULT NULL COMMENT '返工后重新检验的：原来判为不合格的检验单，不再由它放行',
    qty                  DECIMAL(18, 4) NOT NULL COMMENT '数量',
    create_time          DATETIME                DEFAULT NULL COMMENT '创建时间',
    update_time          DATETIME                DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_report_inspection_wo (wo_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '报工与成品检验单的数量对应';

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_report' AND column_name = 'fqc_inspection_id'),
    'INSERT INTO mes_report_inspection (tenant_id, wo_id, report_id, inspection_id, qty, create_time, update_time)
SELECT t.tenant_id, t.wo_id, t.id, t.inspection_id, LEAST(t.good_qty, t.cap - t.prior), NOW(), NOW()
FROM (
    SELECT r.tenant_id, r.wo_id, r.id, r.good_qty, i.id AS inspection_id, i.inspect_qty - i.revoked_qty AS cap,
           SUM(r.good_qty) OVER (PARTITION BY i.id ORDER BY r.id) - r.good_qty AS prior
    FROM mes_report r
    JOIN mes_inspection i ON i.id = r.fqc_inspection_id AND i.type = ''FQC'' AND i.wo_id = r.wo_id
    WHERE r.good_qty > 0
) t
WHERE t.cap > t.prior AND NOT EXISTS (SELECT 1 FROM mes_report_inspection x WHERE x.report_id = t.id)', 'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_report' AND column_name = 'fqc_inspection_id'),
    'ALTER TABLE mes_report DROP COLUMN fqc_inspection_id', 'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
