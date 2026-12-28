package com.lemon.erp.modules.system.service;

import com.lemon.erp.framework.tenant.database.TenantDataCopier;
import com.lemon.erp.framework.tenant.database.TenantDataTransfer;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * 迁移没有 tenant_id 的关联表：用户角色、角色菜单、角色部门
 */
@Component
public class SysTenantDataTransfer implements TenantDataTransfer {

    @Override
    public void copy(TenantDataCopier copier) {
        forEachRelation(copier, (relation, ids) -> copier.copyIn(relation.table(), relation.column(), ids));
    }

    @Override
    public void purge(TenantDataCopier copier) {
        forEachRelation(copier, (relation, ids) -> copier.purgeIn(relation.table(), relation.column(), ids));
    }

    /** @param owner 有 tenant_id 的主表 */
    private record Relation(String table, String column, String owner) {
    }

    private static final List<Relation> RELATIONS = List.of(
            new Relation("sys_user_role", "user_id", "sys_user"),
            new Relation("sys_role_menu", "role_id", "sys_role"),
            new Relation("sys_role_dept", "role_id", "sys_role"));

    private static void forEachRelation(TenantDataCopier copier, BiConsumer<Relation, List<Object>> action) {
        for (Relation relation : RELATIONS) {
            copier.forEachPage(relation.owner(), "tenant_id", copier.tenantId(), "id",
                    page -> action.accept(relation, page.stream().map((Map<String, Object> r) -> r.get("id")).toList()));
        }
    }
}
