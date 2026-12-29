package com.lemon.erp.modules.hr.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lemon.erp.modules.hr.entity.HrPayrollMonth;
import org.apache.ibatis.annotations.Param;

public interface HrPayrollMonthMapper extends BaseMapper<HrPayrollMonth> {

    HrPayrollMonth selectForUpdate(@Param("period") int period);
}
