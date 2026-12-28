package com.lemon.erp.modules.mes.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.modules.mes.dto.OqcUnits;
import com.lemon.erp.modules.mes.entity.MesInspection;
import com.lemon.erp.modules.mes.entity.MesOqcRecheck;
import com.lemon.erp.modules.mes.mapper.MesInspectionMapper;
import com.lemon.erp.modules.mes.mapper.MesOqcRecheckMapper;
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
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 出货检验的放行数量。同一发货通知、物料、批次中，每件拣出的产品只处于一种状态，由最新的一次检验或处置决定，重新拣货新增的必须补检：
 * <ul>
 *     <li>合格：由合格的检验单放行。其中复检合格、原处理单还没有处置的部分记录来源（{@link MesOqcRecheck}），库存仍由原处理单冻结</li>
 *     <li>不合格：在一张处理单中待处置，冻结数量等于待处置数量</li>
 *     <li>处理单放行：让步接收、挑选合格</li>
 *     <li>报废、返工：已经不在拣出的产品中</li>
 * </ul>
 * 再次判为不合格时，原处理单还没有处置的仍由原处理单负责，已经放行的（合格、让步接收）撤回放行、生成新的处理单，已经结束的处置不会恢复。
 * 各方法须在事务中、锁定发货通知（{@link #lock}）之后调用，与拣货、出库、取消依次处理
 */
@Service
@RequiredArgsConstructor
class OqcCoverageService {

    private final MesInspectionMapper inspectionMapper;
    private final MesOqcRecheckMapper recheckMapper;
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
        if (i.getResult() == QcResult.FAIL) {
            BigDecimal handled = reject(i.getSourceNo(), units, again);
            revoke(i.getId(), BigDecimal.ZERO, handled);
            return i.getInspectQty().subtract(handled);
        }
        for (OqcUnits f : units) {
            BigDecimal part = again.min(f.rejected());
            if (part.signum() > 0) {
                MesOqcRecheck r = new MesOqcRecheck();
                r.setDeliveryNo(i.getSourceNo());
                r.setInspectionId(i.getId());
                r.setSourceInspectionId(f.getId());
                r.setQty(part);
                recheckMapper.insert(r);
                again = again.subtract(part);
            }
        }
        return i.getInspectQty();
    }

    /**
     * 再次判为不合格的数量，依次取：复检合格、原处理单还没有处置的（回到原处理单），其他合格的，让步接收、挑选合格的，
     * 仍待处置的（继续由原处理单处置）
     *
     * @return 由原处理单处置的数量，其余由新的处理单处置
     */
    private BigDecimal reject(String deliveryNo, List<OqcUnits> units, BigDecimal again) {
        BigDecimal left = again;
        BigDecimal handled = BigDecimal.ZERO;
        for (MesOqcRecheck r : recheckMapper.selectByDelivery(deliveryNo)) {
            OqcUnits pass = units.stream().filter(u -> u.getId().equals(r.getInspectionId())).findFirst().orElse(null);
            BigDecimal part = pass == null ? BigDecimal.ZERO : left.min(r.getQty());
            if (part.signum() > 0) {
                giveBack(r, part);
                revoke(pass, part);
                handled = handled.add(part);
                left = left.subtract(part);
            }
        }
        // 复检合格的已经在上面退回：合格的检验单剩下的都不在任何处理单中
        for (boolean failed : new boolean[]{false, true}) {
            for (OqcUnits u : units.stream().filter(x -> x.failed() == failed).toList()) {
                BigDecimal part = left.min(u.passed());
                revoke(u, part);
                left = left.subtract(part);
            }
        }
        // 剩余的只能是仍待处置的
        return handled.add(left.min(Decimals.sum(units, OqcUnits::rejected)));
    }

    /** 处理单执行处置、录入挑选结果：待处置的数量以处理结果为准，撤回其中复检合格的数量 */
    void disposed(Long inspectionId, String deliveryNo) {
        List<OqcUnits> units = inspectionMapper.selectOqcUnits(deliveryNo);
        for (MesOqcRecheck r : recheckMapper.selectByDelivery(deliveryNo)) {
            if (r.getSourceInspectionId().equals(inspectionId)) {
                recheckMapper.deleteById(r.getId());
                units.stream().filter(u -> u.getId().equals(r.getInspectionId())).forEach(u -> revoke(u, r.getQty()));
            }
        }
    }

    /** 处理单取消（误判）：复检合格的不再与它关联，继续有效；其余的重新检验 */
    void cancelled(Long inspectionId, String deliveryNo) {
        recheckMapper.selectByDelivery(deliveryNo).stream().filter(r -> r.getSourceInspectionId().equals(inspectionId))
                .forEach(r -> recheckMapper.deleteById(r.getId()));
    }

    // ---------------------------------------------------------------- 内部

    private List<OqcUnits> units(String deliveryNo, Long materialId, String batchNo) {
        List<OqcUnits> all = inspectionMapper.selectOqcUnits(deliveryNo);
        Map<Long, OqcUnits> byId = all.stream().collect(Collectors.toMap(OqcUnits::getId, Function.identity()));
        recheckMapper.selectByDelivery(deliveryNo).forEach(r -> {
            OqcUnits f = byId.get(r.getSourceInspectionId());
            f.setRecheckedQty(f.getRecheckedQty().add(r.getQty()));
        });
        return related(all, materialId, batchNo);
    }

    /** 同一物料、批次的检验单，新的在前 */
    private static List<OqcUnits> related(List<OqcUnits> all, Long materialId, String batchNo) {
        return all.stream().filter(u -> u.getMaterialId().equals(materialId))
                .filter(u -> !StringUtils.hasText(batchNo) || batchNo.trim().equals(u.getBatchNo())).toList();
    }

    private void giveBack(MesOqcRecheck r, BigDecimal qty) {
        if (qty.compareTo(r.getQty()) == 0) {
            recheckMapper.deleteById(r.getId());
        } else {
            recheckMapper.update(Wrappers.<MesOqcRecheck>lambdaUpdate().set(MesOqcRecheck::getQty, r.getQty().subtract(qty))
                    .eq(MesOqcRecheck::getId, r.getId()));
        }
    }

    /** 撤回放行的数量 */
    private void revoke(OqcUnits u, BigDecimal qty) {
        u.setRevokedQty(revoke(u.getId(), Decimals.nz(u.getRevokedQty()), qty));
    }

    private BigDecimal revoke(Long id, BigDecimal revoked, BigDecimal qty) {
        BigDecimal now = revoked.add(qty);
        if (qty.signum() > 0) {
            inspectionMapper.update(Wrappers.<MesInspection>lambdaUpdate().set(MesInspection::getRevokedQty, now).eq(MesInspection::getId, id));
        }
        return now;
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
