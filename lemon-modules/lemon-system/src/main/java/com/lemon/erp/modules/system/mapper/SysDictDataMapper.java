package com.lemon.erp.modules.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lemon.erp.modules.system.entity.SysDictData;
import org.apache.ibatis.annotations.Param;

import java.util.List;

public interface SysDictDataMapper extends BaseMapper<SysDictData> {

    /** 批量插入（新租户复制业务字典） */
    void insertBatch(@Param("list") List<SysDictData> list);

    /** 删除字典类型已不存在的字典数据（平台删除字典类型后，清理租户独立数据库中的数据） */
    int deleteOrphans();
}
