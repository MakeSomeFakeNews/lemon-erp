package com.lemon.erp.modules.mes.service;

import com.lemon.erp.framework.tenant.reset.TenantDataCleaner;
import com.lemon.erp.framework.tenant.reset.TenantResetContext;
import com.lemon.erp.framework.tenant.reset.TenantTable;
import com.lemon.erp.modules.mes.mapper.MesTenantDataMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

/**
 * 账套初始化：生产制造与质量管理。工作中心、日历、BOM、设备、模具、技术文档、检验方案为基础资料
 */
@Component
@Order(70)
@RequiredArgsConstructor
public class MesTenantDataCleaner implements TenantDataCleaner {

    private final MesTenantDataMapper mapper;

    @Override
    public List<TenantTable> tables() {
        return TenantTable.concat(
                TenantTable.business("mes_plan", "mes_mrp_run", "mes_forecast", "mes_outsource_material",
                        "mes_outsource_consume", "mes_mrp_result", "mes_wo_qty_change", "mes_work_order", "mes_wo_material", "mes_wo_op",
                        "mes_report", "mes_report_inspection", "mes_oqc_lot", "mes_dispatch", "mes_op_outsource", "mes_op_outsource_item", "mes_op_outsource_log", "mes_wo_doc", "mes_wo_doc_item", "mes_wo_supplement", "mes_wo_supplement_item",
                        "mes_inspection", "mes_maintenance", "mes_equipment_check", "mes_equipment_check_item", "mes_equipment_stop", "mes_mold_log", "mes_ecn",
                        "qms_inspection_item", "qms_inspection_defect", "qms_ncr", "qms_ncr_line", "qms_capa", "qms_capa_step", "qms_supplier_claim"),
                TenantTable.master("mes_work_center", "mes_shift", "mes_calendar", "mes_bom", "mes_bom_item", "mes_bom_op",
                        "mes_material_plan", "mes_material_substitute", "mes_equipment", "mes_check_item", "mes_mold", "mes_mold_product",
                        "mes_tech_doc", "qms_inspection_plan", "qms_inspection_plan_item"));
    }

    @Override
    public Set<String> masterRecordTypes() {
        return Set.of("mes_doc");
    }

    @Override
    public void clean(TenantResetContext context) {
        context.deleteTables(this, mapper);
    }
}
