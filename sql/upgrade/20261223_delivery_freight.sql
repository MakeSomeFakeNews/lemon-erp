-- #199 销售订单和物流发运的运费结算方式。保留原有运费单据，不重算历史账务。
SET NAMES utf8mb4;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'scm_order' AND column_name = 'freight_settle'),
    'SELECT 1', 'ALTER TABLE scm_order ADD COLUMN freight_settle VARCHAR(16) DEFAULT NULL COMMENT ''销售订单默认运费结算方式 CASH 现结 MONTHLY 月结'' AFTER invoice_kind');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'scm_shipment' AND column_name = 'freight_settle'),
    'SELECT 1', 'ALTER TABLE scm_shipment ADD COLUMN freight_settle VARCHAR(16) DEFAULT NULL COMMENT ''运费结算方式 CASH 现结 MONTHLY 月结'' AFTER freight_ar_bill_id');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'scm_shipment' AND column_name = 'freight_account_id'),
    'SELECT 1', 'ALTER TABLE scm_shipment ADD COLUMN freight_account_id BIGINT DEFAULT NULL COMMENT ''运费现结付款账户'' AFTER freight_settle');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'scm_shipment' AND column_name = 'freight_io_id'),
    'SELECT 1', 'ALTER TABLE scm_shipment ADD COLUMN freight_io_id BIGINT DEFAULT NULL COMMENT ''发运时生成的运费支出单'' AFTER freight_account_id');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
