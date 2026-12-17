SET NAMES utf8mb4;
CREATE TABLE IF NOT EXISTS fin_pos_payment (
    id            BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id     BIGINT NOT NULL DEFAULT 1 COMMENT '租户ID',
    checkout_key  VARCHAR(64) NOT NULL COMMENT '本次结账防重标识',
    line_no       INT NOT NULL COMMENT '收款顺序',
    trade_doc_id  BIGINT NOT NULL COMMENT '销售出库单',
    settlement_id BIGINT NOT NULL COMMENT '收款单',
    PRIMARY KEY (id),
    UNIQUE KEY uk_pos_checkout (checkout_key, line_no, tenant_id),
    UNIQUE KEY uk_pos_receipt (settlement_id, tenant_id),
    KEY idx_pos_doc (trade_doc_id, tenant_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'POS 销售出库单与收款单关联';
