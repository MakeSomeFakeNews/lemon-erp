package com.lemon.erp.framework.tenant.database;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 按表名读写整行，不加租户条件，只由 {@link TableRows} 使用。
 * 表名、列名直接拼入 SQL，只能来自程序中的常量和数据库返回的列名，不接受外部传入
 */
@Mapper
interface TableRowMapper {

    /** @param column 只取该列等于 value 的行，为空取全部；key 不为空时按它排序，取 after 之后的 limit 行 */
    @InterceptorIgnore(tenantLine = "true")
    List<Map<String, Object>> select(@Param("table") String table, @Param("column") String column, @Param("value") Object value,
                                     @Param("key") String key, @Param("after") Object after, @Param("limit") int limit);

    @InterceptorIgnore(tenantLine = "true")
    List<Map<String, Object>> selectIn(@Param("table") String table, @Param("column") String column, @Param("values") Collection<?> values);

    @InterceptorIgnore(tenantLine = "true")
    long count(@Param("table") String table, @Param("column") String column, @Param("value") Object value);

    /** @param rows 每行的值，与 columns 顺序一致 */
    @InterceptorIgnore(tenantLine = "true")
    int insert(@Param("table") String table, @Param("columns") Collection<String> columns, @Param("rows") List<List<Object>> rows);

    @InterceptorIgnore(tenantLine = "true", blockAttack = "true")
    int delete(@Param("table") String table, @Param("column") String column, @Param("value") Object value);

    @InterceptorIgnore(tenantLine = "true")
    int deleteBatch(@Param("table") String table, @Param("column") String column, @Param("value") Object value, @Param("limit") int limit);

    @InterceptorIgnore(tenantLine = "true")
    int deleteIn(@Param("table") String table, @Param("column") String column, @Param("values") Collection<?> values);

    /** 写入指定的主键后，把 PostgreSQL 的自增序列调到最大主键之后；MySQL 自动调整，不需要处理 */
    @InterceptorIgnore(tenantLine = "true")
    Long resetSequence(@Param("table") String table);
}
