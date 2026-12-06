package com.lemon.erp.modules.system.mapper;

import com.lemon.erp.framework.tenant.reset.TenantDataMapper;
import org.apache.ibatis.annotations.Param;

import java.util.Collection;

/**
 * 账套初始化：删除本模块表中本租户的数据（表名由 SysTenantDataCleaner 声明）
 */
public interface SysTenantDataMapper extends TenantDataMapper {

    /**
     * 分批删除变更历史
     *
     * @param keepTypes 保留的业务类型（基础资料），为空时全部删除
     */
    int deleteChangeLogs(@Param("tenantId") Long tenantId, @Param("keepTypes") Collection<String> keepTypes,
                         @Param("limit") int limit);

    /** 分批删除自定义字段的值，参数同 {@link #deleteChangeLogs} */
    int deleteCustomValues(@Param("tenantId") Long tenantId, @Param("keepTypes") Collection<String> keepTypes,
                           @Param("limit") int limit);
}
