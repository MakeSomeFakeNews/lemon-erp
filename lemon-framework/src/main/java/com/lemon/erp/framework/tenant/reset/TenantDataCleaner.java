package com.lemon.erp.framework.tenant.reset;

import java.util.List;
import java.util.Set;

/**
 * 账套初始化：各模块声明本模块的租户表（{@link #tables()}）并删除本模块的数据（{@link #clean}），
 * 只通过本模块的 Mapper 写本模块的表。系统模块按 {@link org.springframework.core.annotation.Order} 顺序调用
 * （下游模块在前：AI、BI、项目、客户、人事、财务、生产、供应链、仓库、流程、监控、系统），
 * 在当前租户的上下文中执行，不包在一个大事务中（每批删除单独提交，失败后重新执行可继续，见 {@link TenantResetContext}）
 */
public interface TenantDataCleaner {

    /** 本模块全部有 tenant_id 的表及处理方式 */
    List<TenantTable> tables();

    /**
     * 附件、变更历史、自定义字段值按业务类型（{@code RecordType.code}）区分：这里返回本模块属于基础资料的类型，
     * 清理范围为 BUSINESS 时保留，其他业务类型的一并删除
     */
    default Set<String> masterRecordTypes() {
        return Set.of();
    }

    /**
     * 删除本模块的数据：一般为 {@code context.deleteTables(this, mapper)}，再处理 {@link TenantTable.Kind#CUSTOM} 的表
     * 和需要随之调整的保留数据（如资金账户的期初）
     */
    void clean(TenantResetContext context);
}
