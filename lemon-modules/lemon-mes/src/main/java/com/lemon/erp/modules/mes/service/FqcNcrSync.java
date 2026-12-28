package com.lemon.erp.modules.mes.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.framework.workflow.FlowApi;
import com.lemon.erp.framework.workflow.FlowStatus;
import com.lemon.erp.modules.mes.entity.QmsNcr;
import com.lemon.erp.modules.mes.entity.QmsNcrLine;
import com.lemon.erp.modules.mes.mapper.QmsNcrLineMapper;
import com.lemon.erp.modules.mes.mapper.QmsNcrMapper;
import com.lemon.erp.modules.mes.model.Disposition;
import com.lemon.erp.modules.mes.model.NcrStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 成品检验不合格的产品之后撤销报工、或返工后重新检验时，同步减少处理单的待处置数量（同一事务，调用前已锁定工单）：
 * <ul>
 *     <li>待评审：减少数量，全部减完时取消</li>
 *     <li>审批中：审批的数量已经不对，撤销审批，按剩下的数量重新评审</li>
 *     <li>待挑选：减少待挑选的数量</li>
 *     <li>已执行的处置不变。判定报废后撤销报工、按报废重新报工的，不减少其余待处置的数量</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
class FqcNcrSync {

    private final QmsNcrMapper ncrMapper;
    private final QmsNcrLineMapper lineMapper;
    private final FlowApi flowApi;

    /**
     * 待处置数量不超过实际还存在的产品：检验单对应的产品 − 已处置并且还在的（让步接收、挑选合格等）。
     * 判定报废的产品可能已经撤销报工、按报废重新报工，
     * 原工单内返工的会重新检验、由新的检验单决定，都不占用
     *
     * @param present 检验单对应的、实际还存在的产品数量
     */
    void sync(Long inspectionId, BigDecimal present, String reason) {
        QmsNcr ncr = active(inspectionId);
        if (ncr == null) {
            return;
        }
        BigDecimal settled = Decimals.sum(lines(ncr), QmsNcrLine::settledQty);
        BigDecimal kept = Decimals.sum(lines(ncr).stream().filter(l -> l.getDisposition() != Disposition.SCRAP
                && !Integer.valueOf(1).equals(l.getReworkInPlace())).toList(), QmsNcrLine::settledQty);
        BigDecimal pending = ncr.getQty().subtract(settled);
        BigDecimal cut = pending.subtract(present.subtract(kept).max(BigDecimal.ZERO));
        if (cut.signum() <= 0) {
            return;
        }
        NcrStatus status = ncr.getStatus();
        if (status == NcrStatus.APPROVING) {
            // 流程结束事件把处理单退回待评审
            if (ncr.getFlowInstanceId() != null && flowApi.getStatus(ncr.getFlowInstanceId()) == FlowStatus.RUNNING) {
                flowApi.cancel(ncr.getFlowInstanceId(), reason);
            }
            status = NcrStatus.OPEN;
        }
        BigDecimal left = pending.subtract(cut);
        for (QmsNcrLine l : lines(ncr)) {
            if (l.done()) {
                continue;
            }
            if (status == NcrStatus.SORTING && left.signum() > 0) {
                lineMapper.update(Wrappers.<QmsNcrLine>lambdaUpdate().set(QmsNcrLine::getQty, left).eq(QmsNcrLine::getId, l.getId()));
            } else {
                lineMapper.deleteById(l.getId());
            }
        }
        if (left.signum() == 0) {
            status = settled.signum() > 0 ? NcrStatus.DONE : NcrStatus.CANCELLED;
        }
        String note = reason + " " + cut.stripTrailingZeros().toPlainString();
        note = StringUtils.hasText(ncr.getResultNote()) ? ncr.getResultNote() + "；" + note : note;
        ncrMapper.update(Wrappers.<QmsNcr>lambdaUpdate()
                .set(status != NcrStatus.CANCELLED, QmsNcr::getQty, ncr.getQty().subtract(cut))
                .set(QmsNcr::getStatus, status)
                .set(status == NcrStatus.DONE, QmsNcr::getDoneTime, LocalDateTime.now())
                .set(QmsNcr::getResultNote, note.length() > 255 ? note.substring(note.length() - 255) : note)
                .set(QmsNcr::getUpdateTime, LocalDateTime.now())
                .eq(QmsNcr::getId, ncr.getId()));
    }

    /** 检验单还没有处置完的处理单 */
    private QmsNcr active(Long inspectionId) {
        return ncrMapper.selectList(Wrappers.<QmsNcr>lambdaQuery().eq(QmsNcr::getInspectionId, inspectionId)
                .in(QmsNcr::getStatus, NcrStatus.OPEN, NcrStatus.APPROVING, NcrStatus.SORTING)).stream().findFirst().orElse(null);
    }

    private List<QmsNcrLine> lines(QmsNcr ncr) {
        return lineMapper.selectByNcrs(List.of(ncr.getId()));
    }
}
