package com.lemon.erp.modules.bi.mapper;

import com.lemon.erp.framework.tenant.reset.TenantDataMapper;

/**
 * 账套初始化：删除本模块表中本租户的数据（表名由 BiTenantDataCleaner 声明）
 */
public interface BiTenantDataMapper extends TenantDataMapper {
}
