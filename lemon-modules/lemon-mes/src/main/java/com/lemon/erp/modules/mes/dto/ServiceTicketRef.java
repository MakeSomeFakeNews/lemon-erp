package com.lemon.erp.modules.mes.dto;

/**
 * 来源服务工单（客户关系模块的客户投诉），保存在不合格品处理单、纠正预防单上
 */
public record ServiceTicketRef(Long id, String ticketNo) {
}
