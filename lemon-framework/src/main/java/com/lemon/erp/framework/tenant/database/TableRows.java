package com.lemon.erp.framework.tenant.database;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 在两个数据库之间搬运整行数据（平台数据的副本、租户迁移到独立数据库），在当前租户所在的数据库中执行。
 * 行为 列名（小写）→ 值；表名、列名只能是程序中的常量
 */
@Component
@RequiredArgsConstructor
public class TableRows {

    /** 每批的行数和大致字节数：避免单条 INSERT 超过 MySQL 的 max_allowed_packet */
    public static final int BATCH = 200;
    private static final long BATCH_BYTES = 4L * 1024 * 1024;

    private final TableRowMapper mapper;
    private final DataSource dataSource;

    /** @param column 只取该列等于 value 的行，为空取全部 */
    public List<Map<String, Object>> select(String table, String column, Object value) {
        return normalize(mapper.select(table, column, value, null, null, 0));
    }

    /** 按 key 升序取 after（为空从头开始）之后的一批，不足 {@link #BATCH} 行表示已取完 */
    public List<Map<String, Object>> selectPage(String table, String column, Object value, String key, Object after) {
        return normalize(mapper.select(table, column, value, key, after, BATCH));
    }

    public List<Map<String, Object>> selectIn(String table, String column, Collection<?> values) {
        List<Map<String, Object>> rows = new ArrayList<>();
        batches(values).forEach(b -> rows.addAll(normalize(mapper.selectIn(table, column, b))));
        return rows;
    }

    public long count(String table, String column, Object value) {
        return mapper.count(table, column, value);
    }

    public void insert(String table, List<Map<String, Object>> rows) {
        // 值为 NULL 的列不在 Map 中，取全部行的列合并
        Set<String> columns = new LinkedHashSet<>();
        rows.forEach(r -> columns.addAll(r.keySet()));
        List<List<Object>> batch = new ArrayList<>();
        long bytes = 0;
        for (Map<String, Object> row : rows) {
            List<Object> values = columns.stream().map(row::get).toList();
            batch.add(values);
            bytes += values.stream().mapToLong(TableRows::size).sum();
            if (batch.size() >= BATCH || bytes >= BATCH_BYTES) {
                mapper.insert(table, columns, batch);
                batch = new ArrayList<>();
                bytes = 0;
            }
        }
        if (!batch.isEmpty()) {
            mapper.insert(table, columns, batch);
        }
    }

    public void delete(String table, String column, Object value) {
        mapper.delete(table, column, value);
    }

    /** 分批删除，每批单独提交，不长时间锁表 */
    public void deleteInBatches(String table, String column, Object value, int size) {
        int n;
        do {
            n = mapper.deleteBatch(table, column, value, size);
        } while (n >= size);
    }

    public void deleteIn(String table, String column, Collection<?> values) {
        batches(values).forEach(b -> mapper.deleteIn(table, column, b));
    }

    public void resetSequence(String table) {
        mapper.resetSequence(table);
    }

    public boolean hasColumn(String table, String column) {
        Connection connection = DataSourceUtils.getConnection(dataSource);
        try (ResultSet columns = connection.getMetaData().getColumns(connection.getCatalog(), connection.getSchema(), table, column)) {
            return columns.next();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
        }
    }

    private static List<List<Object>> batches(Collection<?> values) {
        List<Object> list = new ArrayList<>(new LinkedHashSet<>(values));
        List<List<Object>> result = new ArrayList<>();
        for (int i = 0; i < list.size(); i += BATCH) {
            result.add(list.subList(i, Math.min(i + BATCH, list.size())));
        }
        return result;
    }

    private static List<Map<String, Object>> normalize(List<Map<String, Object>> rows) {
        return rows.stream().map(row -> {
            Map<String, Object> r = new LinkedHashMap<>();
            row.forEach((k, v) -> r.put(k.toLowerCase(Locale.ROOT), detach(v)));
            return r;
        }).collect(Collectors.toCollection(ArrayList::new));
    }

    /** 大字段对象只能在原连接上读取，换成普通的值 */
    private static Object detach(Object value) {
        try {
            if (value instanceof Clob clob) {
                return clob.getSubString(1, (int) clob.length());
            }
            return value instanceof Blob blob ? blob.getBytes(1, (int) blob.length()) : value;
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static long size(Object value) {
        return value instanceof String s ? s.length() * 2L : value instanceof byte[] b ? b.length : 16;
    }
}
