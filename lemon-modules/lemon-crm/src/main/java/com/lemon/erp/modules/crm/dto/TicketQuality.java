package com.lemon.erp.modules.crm.dto;

import com.lemon.erp.modules.mes.model.CapaStatus;
import com.lemon.erp.modules.mes.model.Disposition;
import com.lemon.erp.modules.mes.model.NcrStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 服务工单转出的质量单据及处理进度
 */
public record TicketQuality(List<Ncr> ncrs, List<Capa> capas) {

    public record Ncr(Long id, String ncrNo, String materialName, BigDecimal qty, Disposition disposition, NcrStatus status, String resultNote) {
    }

    public record Capa(Long id, String capaNo, String title, String ownerName, LocalDate dueDate, Integer doneSteps, CapaStatus status) {
    }
}
