-- 出货检验复检合格数量的来源（新表 mes_oqc_recheck）：同一批产品多次检验、处置时不重复放行、冻结。可重复执行

CREATE TABLE IF NOT EXISTS mes_oqc_recheck (
    id                   BIGINT         NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id            BIGINT         NOT NULL DEFAULT 1 COMMENT '租户ID',
    delivery_no          VARCHAR(32)    NOT NULL COMMENT '发货通知单号',
    inspection_id        BIGINT         NOT NULL COMMENT '复检合格的出货检验单',
    source_inspection_id BIGINT         NOT NULL COMMENT '原来判为不合格、处理单还没有处置的出货检验单',
    qty                  DECIMAL(18, 4) NOT NULL COMMENT '数量',
    create_time          DATETIME                DEFAULT NULL COMMENT '创建时间',
    update_time          DATETIME                DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_oqc_recheck_delivery (delivery_no)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '出货检验复检合格数量的来源';
