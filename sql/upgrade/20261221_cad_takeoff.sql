ALTER TABLE mes_mrp_result ADD COLUMN cad_snapshot_id BIGINT NULL, ADD COLUMN cad_plan_id BIGINT NULL, ADD INDEX idx_mes_mrp_result_cad (tenant_id,cad_snapshot_id);
ALTER TABLE scm_order_item ADD COLUMN cad_snapshot_id BIGINT NULL, ADD INDEX idx_scm_order_item_cad (tenant_id,cad_snapshot_id);
ALTER TABLE mes_work_order ADD COLUMN cad_snapshot_id BIGINT NULL, ADD INDEX idx_mes_work_order_cad (tenant_id,cad_snapshot_id);
ALTER TABLE mes_plan ADD COLUMN cad_snapshot_id BIGINT NULL, ADD INDEX idx_mes_plan_cad (tenant_id,cad_snapshot_id);
ALTER TABLE mes_work_order MODIFY bom_id BIGINT NULL;
CREATE TABLE IF NOT EXISTS cad_document (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    order_id BIGINT NOT NULL,
    file_name VARCHAR(255) NOT NULL,
    sha256 CHAR(64) NOT NULL,
    storage_id BIGINT,
    storage_path VARCHAR(512) NOT NULL,
    create_by BIGINT NOT NULL,
    create_time DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
    KEY idx_order (tenant_id, order_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS cad_parse_task (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    document_id BIGINT NOT NULL,
    status VARCHAR(16) NOT NULL,
    parser_version VARCHAR(40) NOT NULL,
    requested_by BIGINT,
    attempt INT NOT NULL DEFAULT 0,
    result MEDIUMTEXT,
    error_message VARCHAR(512),
    update_time DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    KEY idx_cad_queue (status, update_time),
    KEY idx_task (tenant_id, document_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS cad_order_binding (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    order_id BIGINT NOT NULL,
    item_id BIGINT NOT NULL,
    material_id BIGINT NOT NULL,
    task_id BIGINT NOT NULL,
    snapshot_id BIGINT,
    status VARCHAR(16) NOT NULL,
    revision INT NOT NULL DEFAULT 1,
    review MEDIUMTEXT,
    UNIQUE KEY uk_item (tenant_id, item_id),
    KEY idx_order (tenant_id, order_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS cad_bom_snapshot (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    binding_id BIGINT NOT NULL,
    task_id BIGINT NOT NULL,
    product_id BIGINT NOT NULL,
    order_qty DECIMAL(18,4) NOT NULL,
    review MEDIUMTEXT NOT NULL,
    create_by BIGINT NOT NULL,
    create_time DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
    KEY idx_binding (tenant_id,binding_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS cad_bom_snapshot_item (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    snapshot_id BIGINT NOT NULL,
    material_id BIGINT NOT NULL,
    unit_qty DECIMAL(18,4) NOT NULL,
    unit VARCHAR(32) NOT NULL,
    UNIQUE KEY uk_material (tenant_id,snapshot_id,material_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS cad_material_item (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    binding_id BIGINT NOT NULL,
    revision INT NOT NULL,
    detail TEXT NOT NULL,
    KEY idx_review (tenant_id,binding_id,revision)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS cad_material_mapping (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    signature CHAR(64) NOT NULL,
    material_id BIGINT NOT NULL,
    UNIQUE KEY uk_match (tenant_id,signature,material_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS cad_operation_log (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    order_id BIGINT NOT NULL,
    item_id BIGINT,
    action VARCHAR(32) NOT NULL,
    detail MEDIUMTEXT NOT NULL,
    create_by BIGINT,
    create_time DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
    KEY idx_history (tenant_id, order_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

