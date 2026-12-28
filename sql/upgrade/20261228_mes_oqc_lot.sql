-- 出货检验的实物台账（新表 mes_oqc_lot），检验单记录录入时的拣货库位（mes_inspection.pick_location_ids）。
-- 仍在处置的不合格品按冻结库存补记台账；执行过早期开发版 20261228_mes_oqc_recheck.sql 的库删除 mes_oqc_recheck。可重复执行

CREATE TABLE IF NOT EXISTS mes_oqc_lot (
    id                BIGINT         NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id         BIGINT         NOT NULL DEFAULT 1 COMMENT '租户ID',
    delivery_no       VARCHAR(32)    NOT NULL COMMENT '发货通知单号',
    warehouse_id      BIGINT         NOT NULL COMMENT '仓库',
    location_id       BIGINT         NOT NULL DEFAULT 0 COMMENT '库位，0 为未指定',
    material_id       BIGINT         NOT NULL COMMENT '物料',
    batch_no          VARCHAR(64)    NOT NULL DEFAULT '' COMMENT '批次号',
    inspection_id     BIGINT                  DEFAULT NULL COMMENT '放行的检验单（合格，或处理单让步接收、挑选合格），为空不能出库',
    ncr_inspection_id BIGINT                  DEFAULT NULL COMMENT '待处置的处理单来源的检验单，库存由它冻结',
    qty               DECIMAL(18, 4) NOT NULL COMMENT '数量',
    create_time       DATETIME                DEFAULT NULL COMMENT '创建时间',
    update_time       DATETIME                DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_oqc_lot_delivery (delivery_no)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '出货检验的实物台账';

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_inspection' AND column_name = 'pick_location_ids'),
    'SELECT 1', 'ALTER TABLE mes_inspection ADD COLUMN pick_location_ids VARCHAR(2000) DEFAULT NULL COMMENT ''出货检验录入时该批次的拣货库位，逗号分隔'' AFTER batch_no');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

INSERT INTO mes_oqc_lot (tenant_id, delivery_no, warehouse_id, location_id, material_id, batch_no, ncr_inspection_id, qty, create_time, update_time)
SELECT h.tenant_id, h.source_no, h.warehouse_id, h.location_id, h.material_id, h.batch_no, i.id, SUM(h.qty), NOW(), NOW()
FROM wms_stock_hold h
JOIN mes_inspection i ON i.insp_no = h.insp_no AND i.tenant_id = h.tenant_id AND i.source_no = h.source_no AND i.type = 'OQC'
WHERE h.status = 'REJECTED' AND h.qty > 0
  AND EXISTS (SELECT 1 FROM qms_ncr n WHERE n.inspection_id = i.id AND n.status IN ('OPEN', 'APPROVING', 'SORTING'))
  AND NOT EXISTS (SELECT 1 FROM mes_oqc_lot x WHERE x.ncr_inspection_id = i.id)
GROUP BY h.tenant_id, h.source_no, h.warehouse_id, h.location_id, h.material_id, h.batch_no, i.id;

DROP TABLE IF EXISTS mes_oqc_recheck;
