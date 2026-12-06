package com.lemon.erp.framework.tenant.reset;

import java.util.Arrays;
import java.util.List;

/**
 * 有 tenant_id 的表在账套初始化中的处理方式，由所属模块的 {@link TenantDataCleaner} 声明。
 * 每张租户表都必须由某个模块声明一次（{@code DataResetTests} 扫描数据库检查），新增表时同时登记
 *
 * @param name 表名
 * @param kind 处理方式
 */
public record TenantTable(String name, Kind kind) {

    public enum Kind {
        /** 业务数据：两种范围都删除本租户的全部行 */
        BUSINESS,
        /** 基础资料：清理范围为 ALL 时删除本租户的全部行 */
        MASTER,
        /** 保留：配置、账号、日志等，不删除 */
        KEEP,
        /** 由模块在 {@link TenantDataCleaner#clean} 中按条件处理（如保留根部门、只删除门户账号） */
        CUSTOM
    }

    /** 该范围下是否删除全部行 */
    public boolean clearedIn(TenantResetScope scope) {
        return kind == Kind.BUSINESS || kind == Kind.MASTER && scope == TenantResetScope.ALL;
    }

    public static List<TenantTable> business(String... names) {
        return of(Kind.BUSINESS, names);
    }

    public static List<TenantTable> master(String... names) {
        return of(Kind.MASTER, names);
    }

    public static List<TenantTable> keep(String... names) {
        return of(Kind.KEEP, names);
    }

    public static List<TenantTable> custom(String... names) {
        return of(Kind.CUSTOM, names);
    }

    /** 合并多组声明 */
    @SafeVarargs
    public static List<TenantTable> concat(List<TenantTable>... groups) {
        return Arrays.stream(groups).flatMap(List::stream).toList();
    }

    private static List<TenantTable> of(Kind kind, String... names) {
        return Arrays.stream(names).map(n -> new TenantTable(n, kind)).toList();
    }
}
