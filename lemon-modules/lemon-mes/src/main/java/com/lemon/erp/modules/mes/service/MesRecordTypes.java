package com.lemon.erp.modules.mes.service;

import com.lemon.erp.modules.mes.mapper.MesEquipmentCheckMapper;
import com.lemon.erp.framework.record.RecordType;
import com.lemon.erp.framework.record.RecordTypeProvider;
import com.lemon.erp.modules.mes.entity.MesInspection;
import com.lemon.erp.modules.mes.entity.QmsCapa;
import com.lemon.erp.modules.mes.entity.QmsNcr;
import com.lemon.erp.modules.mes.mapper.MesInspectionMapper;
import com.lemon.erp.modules.mes.mapper.MesOpOutsourceMapper;
import com.lemon.erp.modules.mes.mapper.QmsCapaMapper;
import com.lemon.erp.modules.mes.mapper.QmsNcrMapper;
import com.lemon.erp.modules.mes.model.CapaStatus;
import com.lemon.erp.modules.mes.model.InspectionStatus;
import com.lemon.erp.modules.mes.model.NcrStatus;
import com.lemon.erp.modules.mes.mapper.MesEcnMapper;
import com.lemon.erp.modules.mes.mapper.MesTechDocMapper;
import com.lemon.erp.modules.mes.mapper.MesWorkOrderMapper;
import com.lemon.erp.modules.mes.model.MesConstants;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 生产可挂附件、记录变更历史的单据：生产工单（图纸、作业指导书）、技术文档、工程变更，
 * 检验单、不合格品处理单、纠正预防单（现场照片）
 */
@Component
@RequiredArgsConstructor
public class MesRecordTypes implements RecordTypeProvider {

    /** 不合格品处理单（审批人在流程详情中查看附件） */
    static final String NCR = "qms_ncr";

    private final MesWorkOrderMapper workOrderMapper;
    private final MesTechDocMapper docMapper;
    private final MesEcnMapper ecnMapper;
    private final MesOpOutsourceMapper outsourceMapper;
    private final MesInspectionMapper inspectionMapper;
    private final QmsNcrMapper ncrMapper;
    private final MesEquipmentCheckMapper checkMapper;
    private final QmsCapaMapper capaMapper;

    @Override
    public List<RecordType> recordTypes() {
        return List.of(new RecordType("mes_wo", "mes.label.workOrder", "mes:wo:list", "mes:wo:edit",
                        MesConstants.WO_RULE, workOrderMapper::selectById),
                new RecordType("mes_doc", "mes.label.technicalDocument", "mes:doc:list", "mes:doc:edit", null, docMapper::selectById),
                new RecordType("mes_ecn", "mes.label.ecn", "mes:ecn:list", "mes:ecn:edit", null, ecnMapper::selectById),
                new RecordType(MesOpOutsourceService.RECORD, "mes.label.opOutsource", "mes:opOutsource:list", "mes:opOutsource:add,mes:opOutsource:move", null,
                        outsourceMapper::selectById),
                new RecordType(MesEquipmentCheckService.RECORD, "mes.label.equipmentCheck", "mes:eqCheck:list", "mes:eqCheck:add", null, checkMapper::selectById),
                // 质量单据的照片：检验单确认、不合格品提交评审、8D 关闭后锁定，仍可追加，不能删除他人上传的
                new RecordType("mes_inspection", "mes.label.qualityInspection", "mes:qc:list", "mes:qc:add,mes:qc:edit", null, inspectionMapper::selectById)
                        .lockAttachmentsWhen(MesInspection.class, i -> i.getStatus() == InspectionStatus.CONFIRMED),
                new RecordType(NCR, "mes.label.nonconformance", "qms:ncr:list", "qms:ncr:add,qms:ncr:edit", null, ncrMapper::selectById)
                        .lockAttachmentsWhen(QmsNcr.class, n -> n.getStatus() != NcrStatus.OPEN),
                new RecordType("qms_capa", "mes.label.capa", "qms:capa:list", "qms:capa:add,qms:capa:edit", null, capaMapper::selectById)
                        .lockAttachmentsWhen(QmsCapa.class, c -> c.getStatus() == CapaStatus.CLOSED));
    }
}
