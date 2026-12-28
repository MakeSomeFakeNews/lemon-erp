package com.lemon.erp.modules.system.service;

import com.lemon.erp.framework.tenant.TenantContext;
import com.lemon.erp.framework.tenant.database.TableRows;
import com.lemon.erp.modules.system.mapper.SysDictDataMapper;
import com.lemon.erp.modules.system.mapper.SysTenantMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.HashSet;
import java.util.List;
import java.util.Map;

/**
 * 把平台共享的数据复制到租户的独立数据库（只读副本）：权限、消息、大屏等 SQL 要与菜单、套餐、系统字典关联，关联的表必须在同一个库中。
 * 平台库是唯一的来源，副本整表替换，不能在租户库中修改。
 * 系统参数、存储配置、定时任务不复制，由各自的 Service 在平台租户中读取
 */
@Component
@RequiredArgsConstructor
public class SysTenantReplicator {

    private final TableRows rows;
    private final SysTenantMapper tenantMapper;
    private final SysDictDataMapper dictDataMapper;
    private final TransactionTemplate transactionTemplate;

    /**
     * @param column 只复制该列等于 value 的行，为空复制整表
     * @param keepId 是否保留主键；字典数据与租户自己的业务字典在同一张表中，主键由租户库重新生成，避免冲突
     */
    private record Source(String table, String column, Long value, boolean keepId) {
    }

    private static List<Source> sources(Long tenantId) {
        return List.of(
                new Source("sys_menu", null, null, true),
                new Source("sys_tenant_package", null, null, true),
                new Source("sys_tenant_package_menu", null, null, true),
                new Source("sys_dict_type", null, null, true),
                // 平台的字典数据：系统字典供关联查询，业务字典供开通租户和升级脚本复制
                new Source("sys_dict_data", "tenant_id", TenantContext.PLATFORM_TENANT_ID, false),
                // 只有本租户的记录：AI、大屏显示租户名称，保存连接信息前核对数据库
                new Source("sys_tenant", "id", tenantId, true));
    }

    /**
     * 复制到租户的数据库，可重复执行，没有变化的表不写入。
     * 先锁定库中的租户记录再读取平台数据：多个实例同时同步时依次执行，后执行的读到的一定不比先执行的旧
     */
    public void replicate(Long tenantId) {
        TenantContext.runAs(tenantId, () -> transactionTemplate.executeWithoutResult(status -> {
            tenantMapper.lockById(tenantId);
            for (Source source : sources(tenantId)) {
                List<Map<String, Object>> platform = TenantContext.callAs(TenantContext.PLATFORM_TENANT_ID, () -> read(source));
                if (!same(platform, read(source))) {
                    rows.delete(source.table(), source.column(), source.value());
                    rows.insert(source.table(), platform);
                }
            }
            dictDataMapper.deleteOrphans();
        }));
    }

    private List<Map<String, Object>> read(Source s) {
        List<Map<String, Object>> list = rows.select(s.table(), s.column(), s.value());
        if (!s.keepId()) {
            list.forEach(r -> r.remove("id"));
        }
        return list;
    }

    private static boolean same(List<Map<String, Object>> a, List<Map<String, Object>> b) {
        return a.size() == b.size() && new HashSet<>(a).equals(new HashSet<>(b));
    }
}
