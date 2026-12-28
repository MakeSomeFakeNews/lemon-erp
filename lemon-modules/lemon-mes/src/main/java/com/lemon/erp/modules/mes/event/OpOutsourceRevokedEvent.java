package com.lemon.erp.modules.mes.event;

/**
 * 撤销工序委外的收回（同一事务）：财务删除加工费应付单，已核销或已生成凭证的抛异常，收回不能撤销
 */
public record OpOutsourceRevokedEvent(Long reportId) {
}
