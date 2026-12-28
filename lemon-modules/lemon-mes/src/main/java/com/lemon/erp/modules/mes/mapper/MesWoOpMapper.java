package com.lemon.erp.modules.mes.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lemon.erp.modules.mes.entity.MesWoOp;
import org.apache.ibatis.annotations.Param;

import java.math.BigDecimal;
import java.util.List;

public interface MesWoOpMapper extends BaseMapper<MesWoOp> {

    List<MesWoOp> selectByWo(@Param("woId") Long woId);

    /** 工单工序的累计工时、标准工时、合格数和工作中心的人工 / 制造费用率（完工入库的工费） */
    List<MesWoOp> selectCostOps(@Param("woId") Long woId);

    void insertBatch(@Param("list") List<MesWoOp> list);

    /** 累加报工：合格 + 报废累计不超过 maxQty */
    int addReport(@Param("id") Long id, @Param("goodQty") BigDecimal goodQty, @Param("scrapQty") BigDecimal scrapQty,
                  @Param("hours") BigDecimal hours, @Param("maxQty") BigDecimal maxQty);

    /** 撤销报工：扣减累计数量，扣减后的合格数不少于 minGood（下道工序、完工入库已使用的数量） */
    int revokeReport(@Param("id") Long id, @Param("goodQty") BigDecimal goodQty, @Param("scrapQty") BigDecimal scrapQty,
                     @Param("hours") BigDecimal hours, @Param("minGood") BigDecimal minGood);
}
