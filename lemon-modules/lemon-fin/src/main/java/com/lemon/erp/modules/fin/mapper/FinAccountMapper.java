package com.lemon.erp.modules.fin.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lemon.erp.modules.fin.entity.FinAccount;

public interface FinAccountMapper extends BaseMapper<FinAccount> {

    /** 被账务或业务单据使用的科目数（切换会计制度前检查），见 XML */
    int countUsedInBooks();
}
