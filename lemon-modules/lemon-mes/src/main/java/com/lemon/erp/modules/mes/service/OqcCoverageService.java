package com.lemon.erp.modules.mes.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.modules.mes.dto.OqcUnits;
import com.lemon.erp.modules.mes.entity.MesInspection;
import com.lemon.erp.modules.mes.mapper.MesInspectionMapper;
import com.lemon.erp.modules.mes.model.QcResult;
import com.lemon.erp.modules.scm.service.ScmQueryService;
import com.lemon.erp.modules.wms.model.HoldLine;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 出货检验的放行数量。同一发货通知、物料、批次中，每件拣出的产品只由最新的一次决定（检验确认或不合格品处置）放行，重复检验、
 * 复检与让步接收不会叠加，重新拣货新增的数量必须补检：
 * <ul>
 *     <li>确认检验单：先对应拣货中还没有检验的数量，其余是复检，从原检验单转来（原检验单记入 revoked_qty）。
 *         合格的只能转自还没有放行的不合格数量；不合格的转自已放行的数量，已经在其他处理单中待处置的不重复处置</li>
 *     <li>处置不合格品：以处置结果为准，收回之前复检合格的数量</li>
 * </ul>
 * 各方法须在事务中、锁定发货通知（{@link #lock}）之后调用，与拣货、出库、取消依次处理
 */
@Service
@RequiredArgsConstructor
class OqcCoverageService {

    private final MesInspectionMapper inspectionMapper;
    private final ScmQueryService scmQueryService;

    record Key(Long materialId, String batchNo) {

        static Key of(Long materialId, String batchNo) {
            return new Key(materialId, StringUtils.hasText(batchNo) ? batchNo.trim() : "");
        }
    }

    /** 按单号顺序锁定发货通知；涉及工单的先锁定工单 */
    void lock(Collection<String> deliveryNos) {
        deliveryNos.stream().filter(Objects::nonNull).distinct().sorted().forEach(scmQueryService::lockDelivery);
    }

    /** 可以出库的数量，按物料、批次 */
    Map<Key, BigDecimal> passed(String deliveryNo) {
        Map<Key, BigDecimal> map = new HashMap<>();
        inspectionMapper.selectOqcUnits(deliveryNo).forEach(u -> map.merge(Key.of(u.getMaterialId(), u.getBatchNo()), u.passed(), BigDecimal::add));
        return map;
    }

    /** 拣货明细；没有填写批次的包括全部批次 */
    List<HoldLine> picked(String deliveryNo, Long materialId, String batchNo) {
        return scmQueryService.pickedLines(deliveryNo).stream().filter(l -> l.materialId().equals(materialId))
                .filter(l -> !StringUtils.hasText(batchNo) || batchNo.trim().equals(l.batchNo())).toList();
    }

    /** 送检数量不超过拣货数量；合格的，合计也不超过拣货数量 */
    void check(String deliveryNo, Long materialId, String batchNo, BigDecimal qty, QcResult result) {
        BigDecimal picked = Decimals.sum(picked(deliveryNo, materialId, batchNo), HoldLine::qty);
        if (picked.signum() == 0) {
            throw new BizException("mes.error.deliveryNotPicked", deliveryNo);
        }
        if (qty.compareTo(picked) > 0) {
            throw new BizException("mes.error.lotQuantityExceedsPicked", plain(picked));
        }
        if (result == null || result == QcResult.FAIL) {
            return;
        }
        BigDecimal passed = Decimals.sum(units(deliveryNo, materialId, batchNo), OqcUnits::passed);
        if (passed.add(qty).compareTo(picked) > 0) {
            throw new BizException("mes.error.oqcPassExceedsPicked", plain(picked), plain(passed));
        }
    }

    /**
     * 确认检验单，状态变为已确认之前调用
     *
     * @return 由这张检验单决定的数量：不合格的按此冻结库存、生成处理单
     */
    BigDecimal confirm(MesInspection i) {
        BigDecimal picked = Decimals.sum(picked(i.getSourceNo(), i.getMaterialId(), i.getBatchNo()), HoldLine::qty);
        if (picked.signum() == 0 && i.getResult() == QcResult.FAIL) {
            // 已经出库或取消的，只登记不合格
            return i.getInspectQty();
        }
        check(i.getSourceNo(), i.getMaterialId(), i.getBatchNo(), i.getInspectQty(), i.getResult());
        List<OqcUnits> units = units(i.getSourceNo(), i.getMaterialId(), i.getBatchNo());
        BigDecimal fresh = picked.subtract(Decimals.sum(units, OqcUnits::live)).max(BigDecimal.ZERO);
        BigDecimal again = i.getInspectQty().subtract(fresh).max(BigDecimal.ZERO);
        if (i.getResult() != QcResult.FAIL) {
            for (OqcUnits u : units) {
                BigDecimal part = again.min(u.rejected());
                move(u, part);
                again = again.subtract(part);
            }
            return i.getInspectQty();
        }
        BigDecimal own = i.getInspectQty().subtract(reject(units, again));
        setRevoked(i.getId(), i.getInspectQty().subtract(own));
        return own;
    }

    /** 复检不合格：撤回已经放行的，返回已经在其他处理单中处置的数量 */
    private BigDecimal reject(List<OqcUnits> units, BigDecimal again) {
        BigDecimal left = again;
        BigDecimal handled = BigDecimal.ZERO;
        for (OqcUnits p : units.stream().filter(u -> !u.failed()).toList()) {
            BigDecimal part = left.min(p.live());
            move(p, part);
            left = left.subtract(part);
            // 之前不合格、复检合格、再次不合格的，回到原来的处理单
            for (OqcUnits f : units.stream().filter(OqcUnits::failed).toList()) {
                BigDecimal back = part.min(Decimals.nz(f.getRevokedQty()));
                move(f, back.negate());
                part = part.subtract(back);
                handled = handled.add(back);
            }
        }
        for (OqcUnits f : units.stream().filter(OqcUnits::failed).toList()) {
            BigDecimal part = left.min(f.live());
            if (part.compareTo(f.rejected()) <= 0) {
                handled = handled.add(part);
            } else {
                // 让步接收、挑选合格的又判为不合格
                move(f, part);
            }
            left = left.subtract(part);
        }
        return handled;
    }

    /** 处置检验不合格的产品（执行处置、录入挑选结果）：收回之后复检合格的数量，以处置结果为准 */
    void disposed(Long inspectionId, String deliveryNo) {
        List<OqcUnits> all = inspectionMapper.selectOqcUnits(deliveryNo);
        OqcUnits f = all.stream().filter(u -> u.getId().equals(inspectionId)).findFirst().orElse(null);
        if (f == null) {
            return;
        }
        for (OqcUnits p : related(all, f.getMaterialId(), f.getBatchNo())) {
            if (!p.failed() && !p.getConfirmTime().isBefore(f.getConfirmTime())) {
                BigDecimal part = p.live().min(Decimals.nz(f.getRevokedQty()));
                move(p, part);
                move(f, part.negate());
            }
        }
    }

    // ---------------------------------------------------------------- 内部

    private List<OqcUnits> units(String deliveryNo, Long materialId, String batchNo) {
        return related(inspectionMapper.selectOqcUnits(deliveryNo), materialId, batchNo);
    }

    /** 同一物料、批次的检验单，新的在前 */
    private static List<OqcUnits> related(List<OqcUnits> all, Long materialId, String batchNo) {
        return all.stream().filter(u -> u.getMaterialId().equals(materialId))
                .filter(u -> !StringUtils.hasText(batchNo) || batchNo.trim().equals(u.getBatchNo())).toList();
    }

    private void move(OqcUnits u, BigDecimal qty) {
        if (qty.signum() != 0) {
            u.setRevokedQty(Decimals.nz(u.getRevokedQty()).add(qty));
            setRevoked(u.getId(), u.getRevokedQty());
        }
    }

    private void setRevoked(Long id, BigDecimal qty) {
        inspectionMapper.update(Wrappers.<MesInspection>lambdaUpdate().set(MesInspection::getRevokedQty, qty).eq(MesInspection::getId, id));
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
