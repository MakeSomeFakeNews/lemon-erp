package com.lemon.erp.modules.fin.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lemon.erp.modules.fin.entity.FinWoMaterialCost;
import org.apache.ibatis.annotations.Param;

import java.util.Collection;
import java.util.List;

public interface FinWoMaterialCostMapper extends BaseMapper<FinWoMaterialCost> {

    void insertBatch(@Param("list") List<FinWoMaterialCost> list);

    /** 各工单、物料在该期间之前最近一次结转的余额 */
    List<FinWoMaterialCost> selectLatest(@Param("woIds") Collection<Long> woIds, @Param("period") int period);
}
