package com.lemon.erp.modules.mes.event;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 工序委外收回合格（与收回 / 检验确认同一事务）：财务生成加工商的加工费应付单
 *
 * @param reportId 收回生成的报工记录，应付单以它为来源
 * @param orderNo  工序委外单号
 * @param amount   含税加工费 = 合格数量 × 含税单价
 * @param tax      其中税额
 * @param remark   工单、工序、数量说明
 */
public record OpOutsourceAcceptedEvent(Long reportId, String orderNo, Long supplierId, LocalDate date, BigDecimal amount, BigDecimal tax,
                                       String remark) {
}
