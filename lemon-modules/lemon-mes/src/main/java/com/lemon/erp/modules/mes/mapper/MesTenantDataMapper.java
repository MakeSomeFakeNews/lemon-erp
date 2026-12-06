package com.lemon.erp.modules.mes.mapper;

import com.lemon.erp.framework.tenant.reset.TenantDataMapper;

/**
 * 账套初始化：删除本模块表中本租户的数据（表名由 MesTenantDataCleaner 声明）
 */
public interface MesTenantDataMapper extends TenantDataMapper {
}
