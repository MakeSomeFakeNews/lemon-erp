package com.lemon.erp.modules.fin.event;

import java.util.List;

/** 删除、发起冲销或红字记账前，同步检查原项目月结凭证的后续依赖。检查失败回滚整笔操作。 */
public record ProjectVoucherWithdrawal(List<Long> voucherIds) {
}
