package com.lemon.erp.modules.fin.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.lemon.erp.modules.fin.entity.FinCostRun;

public interface FinCostRunMapper extends BaseMapper<FinCostRun> {

    IPage<FinCostRun> selectPageList(IPage<FinCostRun> page);

    /** 业务事务可能已经建立可重复读快照，取得成本截止锁后须用锁定读复核 */
    Integer latestPeriodForUpdate();
}
