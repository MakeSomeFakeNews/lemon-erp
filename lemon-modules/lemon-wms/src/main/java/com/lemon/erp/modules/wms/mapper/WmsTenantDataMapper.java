package com.lemon.erp.modules.wms.mapper;

import com.lemon.erp.framework.tenant.reset.TenantDataMapper;

/**
 * 账套初始化：删除本模块表中本租户的数据（表名由 WmsTenantDataCleaner 声明）
 */
public interface WmsTenantDataMapper extends TenantDataMapper {
}
