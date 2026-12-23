-- #199 销售订单和物流发运的运费结算方式。保留原有运费单据，不重算历史账务。
ALTER TABLE scm_order ADD COLUMN IF NOT EXISTS freight_settle VARCHAR(16);
COMMENT ON COLUMN scm_order.freight_settle IS '销售订单默认运费结算方式 CASH 现结 MONTHLY 月结';
ALTER TABLE scm_shipment ADD COLUMN IF NOT EXISTS freight_settle VARCHAR(16);
COMMENT ON COLUMN scm_shipment.freight_settle IS '运费结算方式 CASH 现结 MONTHLY 月结';
ALTER TABLE scm_shipment ADD COLUMN IF NOT EXISTS freight_account_id BIGINT;
COMMENT ON COLUMN scm_shipment.freight_account_id IS '运费现结付款账户';
ALTER TABLE scm_shipment ADD COLUMN IF NOT EXISTS freight_io_id BIGINT;
COMMENT ON COLUMN scm_shipment.freight_io_id IS '发运时生成的运费支出单';
