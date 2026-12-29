package com.lemon.erp.modules.mes.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.i18n.Messages;
import com.lemon.erp.framework.quality.ShipmentInspection;
import com.lemon.erp.modules.mes.entity.MesInspection;
import com.lemon.erp.modules.mes.entity.MesMaterialPlan;
import com.lemon.erp.modules.mes.mapper.MesInspectionMapper;
import com.lemon.erp.modules.mes.model.InspectionStatus;
import com.lemon.erp.modules.mes.model.QcType;
import com.lemon.erp.modules.mes.service.OqcCoverageService.Key;
import com.lemon.erp.modules.wms.entity.WmsMaterial;
import com.lemon.erp.modules.wms.service.WmsMaterialService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 出货检验（OQC）：物料计划属性设置了「出货需检验」的，发货通知确认拣货后按物料 + 批次生成检验任务，检验合格才能出库。
 * 合格数量见 {@link OqcCoverageService}：每件产品只由最新的检验或处置放行一次
 */
@Component
@RequiredArgsConstructor
public class MesShipmentInspection implements ShipmentInspection {

    private final MesInspectionMapper inspectionMapper;
    private final MesInspectionTaskService taskService;
    private final InspectionTasks inspectionTasks;
    private final OqcCoverageService oqcService;
    private final MesMaterialService materialPlanService;
    private final WmsMaterialService materialService;

    @Override
    public void onPicked(String deliveryNo, Collection<Lot> lots) {
        // 同数量改拣后也不能让已打开的待检表单覆盖替换件。已录入的草稿仍按原实物校验。
        refreshTasks(deliveryNo, true);
    }

    /**
     * 按现在的拣货重新核算检验任务：拣货数量 − 已有检验结论的 − 已经录入、还没有确认的检验单（录入后拣货变化的无效）。
     * 拣货，新建、修改、删除、确认检验单，处置、取消处理单后调用，每个物料、批次一张。发货通知已经出库、取消的不处理
     */
    void refreshTasks(String deliveryNo) {
        refreshTasks(deliveryNo, false);
    }

    private void refreshTasks(String deliveryNo, boolean repicked) {
        List<MesInspection> open = inspectionMapper.selectOpenOqc(deliveryNo);
        Map<Key, BigDecimal> need = oqcService.uninspected(deliveryNo, open);
        if (need.isEmpty()) {
            return;
        }
        need.keySet().removeIf(k -> requiredMaterials(Set.of(k.materialId())).isEmpty());
        Map<Key, MesInspection> tasks = new HashMap<>();
        for (MesInspection i : open) {
            if (i.getStatus() == InspectionStatus.PENDING) {
                tasks.put(Key.of(i.getMaterialId(), i.getBatchNo()), i);
            }
        }
        // 数量制旧客户端用待检单 ID 标识本次送检，不一定有版本号。重新拣货时仅替换尚未录入的任务，
        // 旧页面不能写入替换件，重新读取的新任务仍可正常录入。判退和处置引起的失效仍须核对最新版本。
        Set<Long> quantityMaterials = repicked && !tasks.isEmpty()
                ? materialService.mapByIds(tasks.keySet().stream().map(Key::materialId).toList()).values().stream()
                        .filter(m -> !m.isSerialManaged()).map(WmsMaterial::getId).collect(Collectors.toSet())
                : Set.of();
        need.forEach((k, qty) -> {
            MesInspection task = tasks.remove(k);
            if (task != null && qty.signum() > 0 && quantityMaterials.contains(k.materialId())) {
                inspectionTasks.changeQty(task, BigDecimal.ZERO);
                task = null;
            }
            if (task == null && qty.signum() > 0) {
                taskService.createForDelivery(deliveryNo, k.materialId(), k.batchNo().isEmpty() ? null : k.batchNo(), qty);
            } else if (task != null && (repicked || task.getInspectQty().compareTo(qty) != 0)) {
                inspectionTasks.changeQty(task, qty);
            }
        });
        // 换下的批次
        tasks.values().forEach(t -> inspectionTasks.changeQty(t, BigDecimal.ZERO));
    }

    @Override
    public void onCancelled(String deliveryNo) {
        deletePending(deliveryNo);
    }

    @Override
    public void checkShip(String deliveryNo, Collection<Lot> lots) {
        Map<Key, BigDecimal> required = required(lots);
        if (required.isEmpty()) {
            return;
        }
        Map<Key, BigDecimal> passed = oqcService.passed(deliveryNo);
        List<String> missing = new ArrayList<>();
        required.forEach((k, qty) -> {
            BigDecimal ok = passed.getOrDefault(k, BigDecimal.ZERO);
            if (ok.compareTo(qty) < 0) {
                WmsMaterial m = materialService.get(k.materialId());
                String name = m.getCode() + " " + m.getName() + (k.batchNo().isEmpty() ? "" : " " + k.batchNo());
                missing.add(Messages.get("mes.text.shipmentInspectLine", name, plain(qty), plain(ok)));
            }
        });
        if (!missing.isEmpty()) {
            throw new BizException("mes.error.shipmentNotInspected", String.join(Messages.get("mes.text.backflushSeparator"), missing));
        }
    }

    @Override
    public void checkDirect(Collection<Long> materialIds) {
        Set<Long> required = requiredMaterials(materialIds);
        if (!required.isEmpty()) {
            WmsMaterial m = materialService.get(required.iterator().next());
            throw new BizException("mes.error.shipmentInspectionRequired", m.getCode(), m.getName());
        }
    }

    @Override
    public List<Result> results(String deliveryNo) {
        return inspectionMapper.selectList(Wrappers.<MesInspection>lambdaQuery().eq(MesInspection::getType, QcType.OQC)
                        .eq(MesInspection::getSourceNo, deliveryNo).orderByAsc(MesInspection::getId)).stream()
                .map(i -> new Result(i.getId(), i.getInspNo(), i.getMaterialId(), i.getBatchNo(), i.getInspectQty(), i.getStatus().name(),
                        i.getResult() == null ? null : i.getResult().name())).toList();
    }

    // ---------------------------------------------------------------- 内部

    private void deletePending(String deliveryNo) {
        inspectionMapper.delete(Wrappers.<MesInspection>lambdaQuery().eq(MesInspection::getType, QcType.OQC)
                .eq(MesInspection::getSourceNo, deliveryNo).eq(MesInspection::getStatus, InspectionStatus.PENDING));
    }

    /** 需要检验的物料按批次合计 */
    private Map<Key, BigDecimal> required(Collection<Lot> lots) {
        Set<Long> materials = requiredMaterials(lots.stream().map(Lot::materialId).collect(Collectors.toSet()));
        Map<Key, BigDecimal> map = new LinkedHashMap<>();
        lots.stream().filter(l -> materials.contains(l.materialId())).forEach(l -> map.merge(Key.of(l.materialId(), l.batchNo()), l.qty(), BigDecimal::add));
        return map;
    }

    private Set<Long> requiredMaterials(Collection<Long> materialIds) {
        return materialPlanService.plans(materialIds).values().stream().filter(p -> Integer.valueOf(1).equals(p.getOqcRequired()))
                .map(MesMaterialPlan::getMaterialId).collect(Collectors.toSet());
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
