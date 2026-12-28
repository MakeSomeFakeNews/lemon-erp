package com.lemon.erp.modules.mes.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.modules.mes.entity.MesInspection;
import com.lemon.erp.modules.mes.entity.QmsNcr;
import com.lemon.erp.modules.mes.mapper.MesInspectionMapper;
import com.lemon.erp.modules.mes.mapper.QmsNcrMapper;
import com.lemon.erp.modules.mes.model.NcrStatus;
import com.lemon.erp.modules.mes.model.QcType;
import com.lemon.erp.modules.wms.entity.WmsStockHold;
import com.lemon.erp.modules.wms.model.StockChange;
import com.lemon.erp.modules.wms.service.StockHoldGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/** 出货检验不合格冻结的库存，处理单处置完之前不能手工放行，避免冻结数量与待处置数量不一致 */
@Component
@RequiredArgsConstructor
class MesStockHoldGuard implements StockHoldGuard {

    private final MesInspectionMapper inspectionMapper;
    private final QmsNcrMapper ncrMapper;
    private final OqcSerialHolds serialHolds;

    @Override
    public void checkSerialOutbound(List<StockChange> outgoing) {
        serialHolds.checkOutbound(outgoing);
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
