package com.lemon.erp.modules.scm.mapper;

import com.lemon.erp.framework.tenant.reset.TenantDataMapper;

/**
 * 账套初始化：删除本模块表中本租户的数据（表名由 ScmTenantDataCleaner 声明）
 */
public interface ScmTenantDataMapper extends TenantDataMapper {
}
