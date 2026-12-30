package com.lemon.erp.modules.hr.service;

import com.lemon.erp.framework.tenant.reset.TenantDataCleaner;
import com.lemon.erp.framework.tenant.reset.TenantResetContext;
import com.lemon.erp.framework.tenant.reset.TenantTable;
import com.lemon.erp.modules.hr.mapper.HrTenantDataMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

/**
 * 账套初始化：人力资源。职位、员工档案、劳动合同、薪资档案、社保方案、专项附加扣除为基础资料；班次、节假日保留
 */
@Component
@Order(50)
@RequiredArgsConstructor
public class HrTenantDataCleaner implements TenantDataCleaner {

    private final HrTenantDataMapper mapper;

    @Override
    public List<TenantTable> tables() {
        return TenantTable.concat(
                TenantTable.business("hr_employee_change", "hr_recruit", "hr_candidate", "hr_interview", "hr_training",
                        "hr_training_record", "hr_attendance", "hr_leave", "hr_payroll_month", "hr_payroll", "hr_payroll_item", "hr_perf_plan",
                        "hr_perf_indicator", "hr_perf_appraisal", "hr_perf_score"),
                TenantTable.master("hr_position", "hr_employee", "hr_contract", "hr_salary", "hr_social_scheme",
                        "hr_tax_deduction", "hr_salary_history"),
                TenantTable.keep("hr_shift", "hr_holiday"));
    }

    @Override
    public Set<String> masterRecordTypes() {
        return Set.of("hr_employee");
    }

    @Override
    public void clean(TenantResetContext context) {
        context.deleteTables(this, mapper);
    }
}
