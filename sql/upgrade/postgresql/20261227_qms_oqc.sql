-- 出货检验：物料计划属性增加「出货需检验」，检验类型增加出货检验。可重复执行

ALTER TABLE mes_material_plan ADD COLUMN IF NOT EXISTS oqc_required SMALLINT NOT NULL DEFAULT 0;
COMMENT ON COLUMN mes_material_plan.oqc_required IS '出货需检验 1是：发货通知拣货后生成出货检验任务，合格才能出库';
COMMENT ON COLUMN mes_inspection.type IS '检验类型(字典 mes_qc_type) IQC来料 IPQC过程 FQC成品 FAI首件 OQC出货';
COMMENT ON COLUMN qms_inspection_plan.insp_type IS '检验类型(字典 mes_qc_type) IQC来料 IPQC过程 FQC成品 FAI首件 OQC出货';

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, tag_color, sort, status, builtin, create_time, update_time)
SELECT 'mes_qc_type', '出货检验', 'OQC', 'geekblue', 5, 1, 1, NOW(), NOW()
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'mes_qc_type' AND dict_value = 'OQC');
