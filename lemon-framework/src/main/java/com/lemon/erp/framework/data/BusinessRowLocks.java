package com.lemon.erp.framework.data;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.base.BaseEntity;

import java.util.ArrayList;
import java.util.List;

/** 业务状态流转行锁。调用方在同一业务事务内校验并执行写入。 */
public final class BusinessRowLocks {

    private BusinessRowLocks() {
    }

    /** 同一业务事务中按主键顺序加锁，保留 Mapper 已有的租户拦截。 */
    public static <T extends BaseEntity> List<T> lockRows(BaseMapper<T> mapper, List<Long> ids) {
        List<Long> ordered = ids.stream().distinct().sorted().toList();
        List<T> rows = new ArrayList<>();
        for (int from = 0; from < ordered.size(); from += 500) {
            List<Long> part = ordered.subList(from, Math.min(from + 500, ordered.size()));
            rows.addAll(mapper.selectList(Wrappers.<T>query().in("id", part).orderByAsc("id").last("FOR UPDATE")));
        }
        return rows;
    }

    public static <T extends BaseEntity> T lockRow(BaseMapper<T> mapper, Long id) {
        return mapper.selectOne(Wrappers.<T>query().eq("id", id).last("FOR UPDATE"));
    }
}
