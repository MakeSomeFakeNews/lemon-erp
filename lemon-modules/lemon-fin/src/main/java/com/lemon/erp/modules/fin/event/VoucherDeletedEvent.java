package com.lemon.erp.modules.fin.event;

import java.util.List;

/**
 * 凭证已删除，或已记账的凭证被同期的红字凭证冲销（与删除、红字凭证记账同一事务）。
 * 下游模块（工资、项目等）监听此事件解除来源单据与凭证的关联，以便重新生成
 */
public record VoucherDeletedEvent(List<Long> voucherIds) {
}
