package com.lemon.erp.modules.mes.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.modules.mes.dto.QmsViews;
import com.lemon.erp.modules.mes.entity.MesInspection;
import com.lemon.erp.modules.mes.mapper.MesInspectionMapper;
import com.lemon.erp.modules.mes.model.InspectionStatus;
import com.lemon.erp.modules.mes.model.QcType;
import com.lemon.erp.modules.wms.service.DocNoService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;

/** 待检的检验单：生成、改量（按检验方案重新抽样） */
@Component
@RequiredArgsConstructor
class InspectionTasks {

    private final MesInspectionMapper inspectionMapper;
    private final QmsPlanService planService;
    private final DocNoService docNoService;

    /** 新的待检任务，由调用方补充来源信息后保存 */
    MesInspection newTask(QcType type, String sourceNo, Long materialId, BigDecimal qty) {
        MesInspection task = new MesInspection();
        task.setInspNo(docNoService.next(MesInspectionService.DOC_NO));
        task.setType(type);
        task.setSourceNo(sourceNo);
        task.setMaterialId(materialId);
        task.setDefectQty(BigDecimal.ZERO);
        task.setInspectDate(LocalDate.now());
        task.setStatus(InspectionStatus.PENDING);
        sample(task, qty);
        return task;
    }

    /** 改量后重新抽样；减到 0 时删除。只处理仍待检的，已经开始检验的不变 */
    void changeQty(MesInspection task, BigDecimal qty) {
        if (qty.signum() <= 0) {
            inspectionMapper.delete(Wrappers.<MesInspection>lambdaQuery()
                    .eq(MesInspection::getId, task.getId()).eq(MesInspection::getStatus, InspectionStatus.PENDING));
            return;
        }
        sample(task, qty);
        inspectionMapper.update(Wrappers.<MesInspection>lambdaUpdate()
                .setIncrBy(MesInspection::getRevision, 1)
                .set(MesInspection::getInspectQty, task.getInspectQty()).set(MesInspection::getSampleQty, task.getSampleQty())
                .set(MesInspection::getPlanId, task.getPlanId()).set(MesInspection::getPlanRevision, task.getPlanRevision())
                .set(MesInspection::getSampleCode, task.getSampleCode())
                .set(MesInspection::getAcceptQty, task.getAcceptQty()).set(MesInspection::getRejectQty, task.getRejectQty())
                .eq(MesInspection::getId, task.getId()).eq(MesInspection::getStatus, InspectionStatus.PENDING));
    }

    private void sample(MesInspection task, BigDecimal qty) {
        QmsViews.PlanMatch match = planService.match(task.getType(), task.getMaterialId(), qty);
        task.setInspectQty(qty);
        task.setPlanId(match == null ? null : match.plan().getId());
        task.setPlanRevision(match == null ? null : match.plan().getRevision());
        task.setSampleQty(match == null ? qty : match.sampleQty());
        task.setSampleCode(match == null ? null : match.sampleCode());
        task.setAcceptQty(match == null ? null : match.acceptQty());
        task.setRejectQty(match == null ? null : match.rejectQty());
    }
}
