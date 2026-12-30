package com.lemon.erp.modules.mes.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.modules.mes.entity.MesInspection;
import com.lemon.erp.modules.mes.entity.QmsNcr;
import com.lemon.erp.modules.mes.entity.QmsNcrLine;
import com.lemon.erp.modules.mes.mapper.MesInspectionMapper;
import com.lemon.erp.modules.mes.mapper.QmsNcrLineMapper;
import com.lemon.erp.modules.mes.mapper.QmsNcrMapper;
import com.lemon.erp.modules.mes.model.NcrStatus;
import com.lemon.erp.modules.mes.model.QcType;
import com.lemon.erp.modules.wms.entity.WmsStockHold;
import com.lemon.erp.modules.wms.model.StockChange;
import com.lemon.erp.modules.wms.service.StockHoldGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** 出货检验不合格冻结的库存，处理单处置完之前不能手工放行，避免冻结数量与待处置数量不一致 */
@Component
@RequiredArgsConstructor
class MesStockHoldGuard implements StockHoldGuard {

    private final MesInspectionMapper inspectionMapper;
    private final QmsNcrMapper ncrMapper;
    private final QmsNcrLineMapper lineMapper;
    private final OqcSerialHolds serialHolds;

    @Override
    public void checkSerialOutbound(List<StockChange> outgoing) {
        serialHolds.checkOutbound(outgoing);
    }

    @Override
    public List<String> closedInspections(List<String> inspectionNos) {
        return ncrMapper.selectClosedInspections(inspectionNos);
    }

    @Override
    public Map<String, Set<String>> dispositionRemarks(List<String> inspectionNos) {
        List<QmsNcr> ncrs = ncrMapper.selectInspectionNcrNos(inspectionNos);
        if (ncrs.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<QmsNcrLine>> lines = lineMapper.selectByNcrs(ncrs.stream().map(QmsNcr::getId).toList()).stream()
                .collect(Collectors.groupingBy(QmsNcrLine::getNcrId));
        return ncrs.stream().collect(Collectors.toMap(QmsNcr::getInspNo,
                n -> dispositionRemarks(n.getNcrNo(), lines.getOrDefault(n.getId(), List.of()))));
    }

    /** 旧版整行解冻才写备注，部分处置不改原冻结量。挑选只放行合格部分。 */
    static Set<String> dispositionRemarks(String ncrNo, List<QmsNcrLine> lines) {
        Set<String> remarks = new HashSet<>();
        for (QmsNcrLine line : lines) {
            if (!line.done()) {
                continue;
            }
            String action = switch (line.getDisposition()) {
                case SCRAP -> Decimals.positive(line.getQty()) ? "报废 " : null; // i18n-ignore 旧版放行备注
                case CONCESSION -> Decimals.positive(line.getQty()) ? "让步接收 " : null; // i18n-ignore 旧版放行备注
                case SORT -> Decimals.positive(line.getGoodQty()) ? "挑选合格 " : null; // i18n-ignore 旧版放行备注
                default -> null;
            };
            if (action != null) {
                remarks.add(action + ncrNo);
            }
        }
        return remarks;
    }

    @Override
    public void checkManualRelease(WmsStockHold hold) {
        if (hold.getInspNo() == null) {
            return;
        }
        List<MesInspection> inspections = inspectionMapper.selectList(Wrappers.<MesInspection>lambdaQuery()
                .eq(MesInspection::getInspNo, hold.getInspNo()).eq(MesInspection::getType, QcType.OQC));
        for (MesInspection i : inspections) {
            ncrMapper.selectList(Wrappers.<QmsNcr>lambdaQuery().eq(QmsNcr::getInspectionId, i.getId())
                    .in(QmsNcr::getStatus, NcrStatus.OPEN, NcrStatus.APPROVING, NcrStatus.SORTING)).stream().findFirst().ifPresent(n -> {
                throw new BizException("mes.error.holdReleaseByNcr", n.getNcrNo());
            });
        }
    }
}
