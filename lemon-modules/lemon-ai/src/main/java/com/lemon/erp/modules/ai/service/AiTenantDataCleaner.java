package com.lemon.erp.modules.ai.service;

import com.lemon.erp.framework.tenant.reset.TenantDataCleaner;
import com.lemon.erp.framework.tenant.reset.TenantResetContext;
import com.lemon.erp.framework.tenant.reset.TenantTable;
import com.lemon.erp.modules.ai.mapper.AiTenantDataMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 账套初始化：智能（AI）。会话、数据整理任务、智能报告随业务数据清除；模型配置和 token 用量（月度上限、费用核对）保留
 */
@Component
@Order(10)
@RequiredArgsConstructor
public class AiTenantDataCleaner implements TenantDataCleaner {

    private final AiTenantDataMapper mapper;

    @Override
    public List<TenantTable> tables() {
        return TenantTable.concat(
                TenantTable.business("ai_conversation", "ai_message", "ai_cleanse_task", "ai_cleanse_suggestion", "ai_report"),
                TenantTable.keep("ai_config", "ai_usage"));
    }

    @Override
    public void clean(TenantResetContext context) {
        context.deleteTables(this, mapper);
    }
}
