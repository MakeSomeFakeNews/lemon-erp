package com.lemon.erp.framework.tenant.reset;

import org.apache.ibatis.annotations.Param;

/**
 * 账套初始化时删除本模块表中本租户的行。各模块的 Mapper 继承此接口，在本模块的 mapper XML 中实现
 * （{@code DELETE FROM ${table} WHERE tenant_id = #{tenantId} LIMIT #{limit}}），只传入本模块声明的表名
 */
public interface TenantDataMapper {

    /**
     * 删除一批
     *
     * @param table    表名（来自本模块 {@link TenantDataCleaner#tables()}，由 {@link TenantResetContext} 校验）
     * @param tenantId 租户
     * @param limit    每批最多删除的行数
     * @return 删除的行数，小于 limit 表示已删完
     */
    int deleteTenantRows(@Param("table") String table, @Param("tenantId") Long tenantId, @Param("limit") int limit);
}
