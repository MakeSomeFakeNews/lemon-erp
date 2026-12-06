package com.lemon.erp.modules.crm.mapper;

import com.lemon.erp.framework.tenant.reset.TenantDataMapper;

/**
 * 账套初始化：删除本模块表中本租户的数据（表名由 CrmTenantDataCleaner 声明）
 */
public interface CrmTenantDataMapper extends TenantDataMapper {
}
