-- 出货检验：物料计划属性增加「出货需检验」，检验类型增加出货检验。可重复执行

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_material_plan' AND column_name = 'oqc_required'),
    'SELECT 1', 'ALTER TABLE mes_material_plan ADD COLUMN oqc_required TINYINT NOT NULL DEFAULT 0 COMMENT ''出货需检验 1是：发货通知拣货后生成出货检验任务，合格才能出库'' AFTER fqc_required');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

ALTER TABLE mes_inspection MODIFY COLUMN type VARCHAR(16) NOT NULL COMMENT '检验类型(字典 mes_qc_type) IQC来料 IPQC过程 FQC成品 FAI首件 OQC出货';
ALTER TABLE qms_inspection_plan MODIFY COLUMN insp_type VARCHAR(16) NOT NULL COMMENT '检验类型(字典 mes_qc_type) IQC来料 IPQC过程 FQC成品 FAI首件 OQC出货';

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, tag_color, sort, status, builtin, create_time, update_time)
SELECT 'mes_qc_type', '出货检验', 'OQC', 'geekblue', 5, 1, 1, NOW(), NOW()
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'mes_qc_type' AND dict_value = 'OQC');
