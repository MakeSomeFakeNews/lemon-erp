package com.lemon.erp.modules.mes.service;

import com.lemon.erp.modules.wms.service.WmsWarehouseService;
import com.lemon.erp.modules.wms.model.WarehouseType;
import com.lemon.erp.modules.wms.entity.WmsWarehouse;
import com.lemon.erp.modules.wms.entity.WmsMaterial;
import com.lemon.erp.common.enums.EnableStatus;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.framework.data.DetailLines;
import com.lemon.erp.modules.mes.dto.MaterialPlanRequest;
import com.lemon.erp.modules.mes.dto.MaterialPlanView;
import com.lemon.erp.modules.mes.dto.SubstituteRequest;
import com.lemon.erp.modules.mes.entity.MesMaterialPlan;
import com.lemon.erp.modules.mes.entity.MesMaterialSubstitute;
import com.lemon.erp.modules.mes.mapper.MesMaterialPlanMapper;
import com.lemon.erp.modules.mes.mapper.MesMaterialSubstituteMapper;
import com.lemon.erp.modules.mes.model.SupplyType;
import com.lemon.erp.modules.wms.service.WmsMaterialService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 物料的生产计划属性和替代料：物料主数据只有仓库物料一份，计划属性在「物料管理」页面的生产计划分区维护。
 * <ul>
 *   <li>物料属性：自制 / 采购 / 委外 / 虚拟件，未设置时有默认 BOM 为自制、否则为采购</li>
 *   <li>提前期、最小批量、批量倍数：MRP 和缺料下单计算建议数量与日期</li>
 *   <li>允许超领比例：工单领料的上限，超出部分须走补料申请</li>
 *   <li>倒冲：完工入库时从倒冲仓库自动扣料，不需要逐单领料（{@link WoBackflushService}）</li>
 *   <li>替代料：齐套分析中缺料时可以切换</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class MesMaterialService {

    private final MesMaterialPlanMapper planMapper;
    private final MesMaterialSubstituteMapper substituteMapper;
    private final WmsMaterialService materialService;
    private final WmsWarehouseService warehouseService;

    /** 一组物料的计划属性摘要，最多 500 个 */
    public List<MaterialPlanView> views(List<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        if (ids.size() > 500) {
            throw new BizException("mes.error.mostMaterialsPerQuery");
        }
        return planMapper.selectViews(ids);
    }

    public MaterialPlanView detail(Long id) {
        List<MaterialPlanView> views = planMapper.selectViews(List.of(id));
        if (views.isEmpty()) {
            throw new BizException("mes.error.materialNotFound");
        }
        MaterialPlanView view = views.get(0);
        view.setSubstitutes(substitutes(List.of(id)).getOrDefault(id, List.of()));
        view.setWhereUsed(planMapper.selectWhereUsed(id));
        return view;
    }

    /** 保存计划属性和替代料（替代料整体替换） */
    @Transactional
    public void savePlan(Long id, MaterialPlanRequest req) {
        WmsMaterial material = materialService.get(id);
        WmsMaterialService.checkStockable(material);
        List<SubstituteRequest> subs = req.substitutes() == null ? List.of() : req.substitutes();
        Set<Long> seen = new HashSet<>();
        for (SubstituteRequest s : subs) {
            if (s.substituteId().equals(id)) {
                throw new BizException("mes.error.substituteCannotMaterialItself");
            }
            if (!seen.add(s.substituteId())) {
                throw new BizException("mes.error.duplicateSubstitute");
            }
        }
        materialService.getStockable(seen);
        SupplyType type = req.supplyType();
        if (type == SupplyType.PHANTOM && !subs.isEmpty()) {
            throw new BizException("mes.error.phantomItemsNeitherStockedNorIssued");
        }

        MesMaterialPlan plan = new MesMaterialPlan();
        plan.setMaterialId(id);
        plan.setSupplyType(type);
        plan.setLeadDays(req.leadDays());
        plan.setMinLot(req.minLot());
        plan.setLotMultiple(req.lotMultiple());
        plan.setOverIssueRate(Decimals.nz(req.overIssueRate()));
        plan.setPlanner(req.planner() == null || req.planner().isBlank() ? null : req.planner().trim());
        plan.setFqcRequired(Integer.valueOf(1).equals(req.fqcRequired()) ? 1 : 0);
        plan.setOqcRequired(Integer.valueOf(1).equals(req.oqcRequired()) ? 1 : 0);
        boolean backflush = Integer.valueOf(1).equals(req.backflush());
        if (backflush) {
            checkBackflush(material, type, req.backflushWarehouseId());
        }
        plan.setBackflush(backflush ? 1 : 0);
        plan.setBackflushWarehouseId(backflush ? req.backflushWarehouseId() : null);
        MesMaterialPlan old = planMapper.selectOne(Wrappers.<MesMaterialPlan>lambdaQuery().eq(MesMaterialPlan::getMaterialId, id));
        if (old == null) {
            planMapper.insert(plan);
        } else {
            // 可为空的字段要能清空，不用 updateById
            planMapper.update(Wrappers.<MesMaterialPlan>lambdaUpdate()
                    .set(MesMaterialPlan::getSupplyType, plan.getSupplyType())
                    .set(MesMaterialPlan::getLeadDays, plan.getLeadDays())
                    .set(MesMaterialPlan::getMinLot, plan.getMinLot())
                    .set(MesMaterialPlan::getLotMultiple, plan.getLotMultiple())
                    .set(MesMaterialPlan::getOverIssueRate, plan.getOverIssueRate())
                    .set(MesMaterialPlan::getPlanner, plan.getPlanner())
                    .set(MesMaterialPlan::getFqcRequired, plan.getFqcRequired())
                    .set(MesMaterialPlan::getOqcRequired, plan.getOqcRequired())
                    .set(MesMaterialPlan::getBackflush, plan.getBackflush())
                    .set(MesMaterialPlan::getBackflushWarehouseId, plan.getBackflushWarehouseId())
                    .set(MesMaterialPlan::getUpdateTime, LocalDateTime.now())
                    .eq(MesMaterialPlan::getId, old.getId()));
        }

        DetailLines.replace(substituteMapper, MesMaterialSubstitute::getMaterialId, id, subs.stream().map(s -> {
            MesMaterialSubstitute x = new MesMaterialSubstitute();
            x.setSubstituteId(s.substituteId());
            x.setRatio(s.ratio());
            x.setPriority(s.priority() == null ? 1 : s.priority());
            x.setRemark(s.remark());
            return x;
        }).toList(), MesMaterialSubstitute::setMaterialId, substituteMapper::insertBatch);
    }

    /** 倒冲：序列号物料要逐个指定序列号、虚拟件不入库，不能倒冲；仓库须启用，不能是不良品仓、寄售仓 */
    private void checkBackflush(WmsMaterial material, SupplyType type, Long warehouseId) {
        if (material.isSerialManaged()) {
            throw new BizException("mes.error.backflushSerialNotAllowed");
        }
        if (type == SupplyType.PHANTOM) {
            throw new BizException("mes.error.phantomItemsNeitherStockedNorIssued");
        }
        if (warehouseId == null) {
            throw new BizException("mes.error.backflushWarehouseRequired");
        }
        WmsWarehouse warehouse = warehouseService.get(warehouseId);
        if (warehouse.getStatus() != EnableStatus.ENABLED || WarehouseType.UNAVAILABLE.contains(warehouse.getType())) {
            throw new BizException("mes.error.backflushWarehouseInvalid", warehouse.getName());
        }
    }

    // ---------------------------------------------------------------- 供 MRP、工单、齐套分析使用
    /** 物料 ID → 计划属性（没有设置的不在结果中） */
    public Map<Long, MesMaterialPlan> plans(Collection<Long> materialIds) {
        if (materialIds.isEmpty()) {
            return Map.of();
        }
        return planMapper.selectByMaterialIds(materialIds).stream()
                .collect(Collectors.toMap(MesMaterialPlan::getMaterialId, Function.identity()));
    }

    /** 主料 ID → 替代料（按优先级） */
    public Map<Long, List<MesMaterialSubstitute>> substitutes(Collection<Long> materialIds) {
        if (materialIds.isEmpty()) {
            return Map.of();
        }
        return substituteMapper.selectByMaterialIds(materialIds).stream()
                .collect(Collectors.groupingBy(MesMaterialSubstitute::getMaterialId));
    }

    /** 生效的物料属性：设置的，或有默认 BOM 为自制、否则为采购 */
    public static SupplyType supplyType(MesMaterialPlan plan, boolean hasBom) {
        SupplyType type = plan == null ? null : plan.getSupplyType();
        return type != null ? type : hasBom ? SupplyType.MAKE : SupplyType.BUY;
    }

    /**
     * 按批量规则取整的建议数量：不低于最小批量和最小起订量，再向上取整到批量倍数；序列号物料取整数
     *
     * @param minQty 采购件默认供应商的最小起订量，可为空
     */
    public static BigDecimal lotSize(BigDecimal net, MesMaterialPlan plan, boolean serial, BigDecimal minQty) {
        if (net.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        BigDecimal qty = net;
        if (plan != null && plan.getMinLot() != null) {
            qty = qty.max(plan.getMinLot());
        }
        if (minQty != null) {
            qty = qty.max(minQty);
        }
        if (plan != null && plan.getLotMultiple() != null && plan.getLotMultiple().signum() > 0) {
            BigDecimal m = plan.getLotMultiple();
            qty = qty.divide(m, 0, RoundingMode.CEILING).multiply(m);
        }
        if (serial) {
            qty = qty.setScale(0, RoundingMode.CEILING);
        }
        return qty;
    }

    /** 允许超领比例（%），没有设置为 0 */
    public static BigDecimal overIssueRate(MesMaterialPlan plan) {
        return plan == null ? BigDecimal.ZERO : Decimals.nz(plan.getOverIssueRate());
    }

}
