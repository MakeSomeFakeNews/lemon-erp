-- 修复中文乱码：升级脚本曾以 latin1 连接执行（如 Docker 容器内的 mysql 未指定字符集），新增的菜单、字典、审批流程名称显示为乱码。
-- 只处理能完整还原为 UTF-8 中文的乱码，正常的中文、英文和手工修改过的名称不变。没有乱码的库执行后没有变化，可重复执行。
-- 只用于 MySQL，PostgreSQL 不受影响。
SET NAMES utf8mb4;

UPDATE sys_menu SET name = CONVERT(CAST(CONVERT(name USING latin1) AS BINARY) USING utf8mb4)
WHERE CONVERT(CONVERT(name USING latin1) USING utf8mb4) COLLATE utf8mb4_bin = name COLLATE utf8mb4_bin
  AND CONVERT(CAST(CONVERT(name USING latin1) AS BINARY) USING utf8mb4) COLLATE utf8mb4_bin <> name COLLATE utf8mb4_bin;

UPDATE sys_dict_type SET name = CONVERT(CAST(CONVERT(name USING latin1) AS BINARY) USING utf8mb4)
WHERE CONVERT(CONVERT(name USING latin1) USING utf8mb4) COLLATE utf8mb4_bin = name COLLATE utf8mb4_bin
  AND CONVERT(CAST(CONVERT(name USING latin1) AS BINARY) USING utf8mb4) COLLATE utf8mb4_bin <> name COLLATE utf8mb4_bin;
UPDATE sys_dict_type SET remark = CONVERT(CAST(CONVERT(remark USING latin1) AS BINARY) USING utf8mb4)
WHERE CONVERT(CONVERT(remark USING latin1) USING utf8mb4) COLLATE utf8mb4_bin = remark COLLATE utf8mb4_bin
  AND CONVERT(CAST(CONVERT(remark USING latin1) AS BINARY) USING utf8mb4) COLLATE utf8mb4_bin <> remark COLLATE utf8mb4_bin;

UPDATE sys_dict_data SET dict_label = CONVERT(CAST(CONVERT(dict_label USING latin1) AS BINARY) USING utf8mb4)
WHERE CONVERT(CONVERT(dict_label USING latin1) USING utf8mb4) COLLATE utf8mb4_bin = dict_label COLLATE utf8mb4_bin
  AND CONVERT(CAST(CONVERT(dict_label USING latin1) AS BINARY) USING utf8mb4) COLLATE utf8mb4_bin <> dict_label COLLATE utf8mb4_bin;
UPDATE sys_dict_data SET remark = CONVERT(CAST(CONVERT(remark USING latin1) AS BINARY) USING utf8mb4)
WHERE CONVERT(CONVERT(remark USING latin1) USING utf8mb4) COLLATE utf8mb4_bin = remark COLLATE utf8mb4_bin
  AND CONVERT(CAST(CONVERT(remark USING latin1) AS BINARY) USING utf8mb4) COLLATE utf8mb4_bin <> remark COLLATE utf8mb4_bin;

UPDATE wf_model SET name = CONVERT(CAST(CONVERT(name USING latin1) AS BINARY) USING utf8mb4)
WHERE CONVERT(CONVERT(name USING latin1) USING utf8mb4) COLLATE utf8mb4_bin = name COLLATE utf8mb4_bin
  AND CONVERT(CAST(CONVERT(name USING latin1) AS BINARY) USING utf8mb4) COLLATE utf8mb4_bin <> name COLLATE utf8mb4_bin;
UPDATE wf_model SET remark = CONVERT(CAST(CONVERT(remark USING latin1) AS BINARY) USING utf8mb4)
WHERE CONVERT(CONVERT(remark USING latin1) USING utf8mb4) COLLATE utf8mb4_bin = remark COLLATE utf8mb4_bin
  AND CONVERT(CAST(CONVERT(remark USING latin1) AS BINARY) USING utf8mb4) COLLATE utf8mb4_bin <> remark COLLATE utf8mb4_bin;
UPDATE wf_model SET design_json = CONVERT(CAST(CONVERT(design_json USING latin1) AS BINARY) USING utf8mb4)
WHERE CONVERT(CONVERT(design_json USING latin1) USING utf8mb4) COLLATE utf8mb4_bin = design_json COLLATE utf8mb4_bin
  AND CONVERT(CAST(CONVERT(design_json USING latin1) AS BINARY) USING utf8mb4) COLLATE utf8mb4_bin <> design_json COLLATE utf8mb4_bin;

-- 报废出库草稿按中文备注关联处理单，字符集不对时没有关联上，重新回填。
UPDATE wms_stock_doc SET hold_source_no = (SELECT MAX(n.ncr_no) FROM qms_ncr n WHERE n.tenant_id = wms_stock_doc.tenant_id
                                          AND wms_stock_doc.remark = CONCAT('不合格品报废 ', n.ncr_no))
WHERE kind = 'OUT' AND biz_type = 'SCRAP' AND status IN ('DRAFT', 'APPROVING') AND hold_source_no IS NULL AND remark LIKE '不合格品报废 %';
