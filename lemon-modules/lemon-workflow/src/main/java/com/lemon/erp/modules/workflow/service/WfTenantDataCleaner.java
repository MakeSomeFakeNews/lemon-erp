package com.lemon.erp.modules.workflow.service;

import com.lemon.erp.framework.tenant.reset.TenantDataCleaner;
import com.lemon.erp.framework.tenant.reset.TenantResetContext;
import com.lemon.erp.framework.tenant.reset.TenantTable;
import com.lemon.erp.modules.workflow.mapper.WfTenantDataMapper;
import lombok.RequiredArgsConstructor;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.history.HistoricProcessInstance;
import org.flowable.engine.runtime.ProcessInstance;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 账套初始化：流程中心。流程模型和已部署的流程定义保留；本租户的流程实例（运行中的待办、历史的审批记录和意见）
 * 与抄送记录都是业务数据，两种范围都删除。流程实例按 Flowable 的 TENANT_ID_ 查询，经引擎接口分批删除
 * （同时删除任务、变量、意见、身份关联等关联数据），不直接写 ACT_* 表
 */
@Component
@Order(100)
@RequiredArgsConstructor
public class WfTenantDataCleaner implements TenantDataCleaner {

    /** 每批删除的流程实例数 */
    private static final int BATCH = 500;
    /** 删除运行中流程实例的原因（记入引擎） */
    private static final String DELETE_REASON = "TENANT_RESET";

    private final WfTenantDataMapper mapper;
    private final RuntimeService runtimeService;
    private final HistoryService historyService;

    @Override
    public List<TenantTable> tables() {
        return TenantTable.concat(
                TenantTable.business("wf_copy"),
                TenantTable.keep("wf_model"));
    }

    @Override
    public void clean(TenantResetContext context) {
        context.deleteTables(this, mapper);
        String tenant = String.valueOf(context.tenantId());
        List<String> ids;
        do {
            ids = runtimeService.createProcessInstanceQuery().processInstanceTenantId(tenant).listPage(0, BATCH)
                    .stream().map(ProcessInstance::getId).toList();
            if (!ids.isEmpty()) {
                runtimeService.bulkDeleteProcessInstances(ids, DELETE_REASON);
            }
        } while (ids.size() >= BATCH);
        do {
            ids = historyService.createHistoricProcessInstanceQuery().processInstanceTenantId(tenant).listPage(0, BATCH)
                    .stream().map(HistoricProcessInstance::getId).toList();
            if (!ids.isEmpty()) {
                historyService.bulkDeleteHistoricProcessInstances(ids);
                context.count("act_hi_procinst", ids.size());
            }
        } while (ids.size() >= BATCH);
    }
}
