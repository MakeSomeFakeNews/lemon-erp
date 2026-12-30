package com.lemon.erp.modules.fin.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lemon.erp.modules.fin.entity.FinBookControl;
import org.apache.ibatis.annotations.Param;

public interface FinBookControlMapper extends BaseMapper<FinBookControl> {

    FinBookControl get(@Param("kind") String kind, @Param("tenantId") Long tenantId);

    FinBookControl lock(@Param("kind") String kind, @Param("tenantId") Long tenantId, @Param("nowait") boolean nowait);

    FinBookControl lockForPosting(@Param("kind") String kind, @Param("tenantId") Long tenantId);

    int advance(@Param("id") Long id);
}
