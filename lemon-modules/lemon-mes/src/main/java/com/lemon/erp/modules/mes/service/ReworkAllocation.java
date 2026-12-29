package com.lemon.erp.modules.mes.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.modules.mes.entity.MesWoMaterial;
import com.lemon.erp.modules.mes.entity.MesWorkOrder;
import com.lemon.erp.modules.mes.entity.QmsNcr;
import com.lemon.erp.modules.mes.entity.QmsNcrLine;
import com.lemon.erp.modules.mes.mapper.MesWoMaterialMapper;
import com.lemon.erp.modules.mes.mapper.MesWorkOrderMapper;
import com.lemon.erp.modules.mes.mapper.QmsNcrLineMapper;
import com.lemon.erp.modules.mes.mapper.QmsNcrMapper;
import com.lemon.erp.modules.mes.model.WorkOrderSource;
import com.lemon.erp.modules.mes.model.WorkOrderStatus;
import com.lemon.erp.modules.mes.model.WorkOrderType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 一次返工处置对应一张返工工单及其拆分后代。独立新建的返工单不计入其来源工单的数量。
 * 旧版拆出的子单是普通工单，可能改过产品或领用原料，返工单也可能领用了原料或替代料。
 * 母单和后代使用相同的规则：类型、产品一致，并且只计入领用（或计划领用）返工产品本身的数量
 */
@Component
@RequiredArgsConstructor
class ReworkAllocation {

    private final MesWorkOrderMapper orderMapper;
    private final QmsNcrMapper ncrMapper;
    private final QmsNcrLineMapper lineMapper;
    private final MesWoMaterialMapper materialMapper;

    /**
     * 拆分关系不可变。按主键顺序一次锁定待操作工单及其祖先，兄弟工单的改量、拆分、删除和提前关闭都先经过同一根单。
     * 仅返回需要核对处置数量的返工根单，调用方在 READ COMMITTED 事务获得锁后再读数量。
     * 旧版允许删除已拆分的母单：母单不存在时以其主键为根，连同同源的子单一起锁定，处置仍引用它的继续核对数量，否则按独立工单处理。
     */
    Set<Long> lock(Collection<Long> ids) {
        Set<Long> all = new TreeSet<>(ids);
        Set<Long> roots = new TreeSet<>();
        Collection<Long> level = all;
        while (!level.isEmpty()) {
            Set<Long> parents = new HashSet<>();
            List<MesWorkOrder> current = orderMapper.selectByIds(level);
            if (current.size() != level.size()) {
                // 不能以尚未提交、读不到的工单作为无关联工单继续等待并改量。
                if (level == all) {
                    throw new BizException("mes.error.workOrderDoesNotExistAccess");
                }
                Set<Long> missing = new TreeSet<>(level);
                current.forEach(wo -> missing.remove(wo.getId()));
                roots.addAll(missing);
                splitsOf(missing).forEach(wo -> all.add(wo.getId()));
            }
            for (MesWorkOrder wo : current) {
                if (wo.getSource() == WorkOrderSource.SPLIT && wo.getSourceWoId() != null) {
                    parents.add(wo.getSourceWoId());
                } else if (wo.getWoType() == WorkOrderType.REWORK) {
                    roots.add(wo.getId());
                }
            }
            parents.removeAll(all);
            level = parents;
            all.addAll(parents);
        }
        all.forEach(orderMapper::lock);
        return roots;
    }

    /**
     * 先核算整笔变更后的数量。已关闭工单的未生产余量不再承担返工责任。
     *
     * @param replacements 工单 → 变更后的数量
     * @param regenerated  变更同时按返工重新生成用料（修改草稿），否则按现有用料计算
     */
    void check(Set<Long> roots, Map<Long, BigDecimal> replacements, boolean regenerated) {
        for (Long id : roots) {
            // 分次评审时表头只指向最后一张返工单，优先取对应明细。旧版只有表头时按整单数量保护。
            List<QmsNcrLine> lines = lineMapper.selectList(Wrappers.<QmsNcrLine>lambdaQuery().eq(QmsNcrLine::getReworkWoId, id));
            BigDecimal required = lines.isEmpty()
                    ? Decimals.sum(ncrMapper.selectList(Wrappers.<QmsNcr>lambdaQuery().eq(QmsNcr::getReworkWoId, id)), QmsNcr::getQty)
                    : Decimals.sum(lines, QmsNcrLine::getQty);
            if (required.signum() <= 0) {
                continue;
            }
            MesWorkOrder root = orderMapper.selectById(id);
            List<MesWorkOrder> level = root == null ? splitsOf(List.of(id)) : List.of(root);
            BigDecimal total = BigDecimal.ZERO;
            while (!level.isEmpty()) {
                for (MesWorkOrder wo : level) {
                    total = total.add(assigned(wo, root, replacements.get(wo.getId()), regenerated));
                }
                level = splitsOf(level.stream().map(MesWorkOrder::getId).toList());
            }
            if (total.compareTo(required) < 0) {
                String qty = required.stripTrailingZeros().toPlainString();
                throw root == null ? new BizException("mes.error.reworkParentMissing", qty)
                        : new BizException("mes.error.reworkQuantityBelowDisposition", root.getWoNo(), qty);
            }
        }
    }

    /** 返工工单已完工、报废的数量是否都实际领用了返工产品本身 */
    boolean consumed(MesWorkOrder wo) {
        if (wo.getWoType() != WorkOrderType.REWORK) {
            return true;
        }
        MesWoMaterial self = self(wo);
        return self != null && self.getIssuedQty().compareTo(wo.getFinishedQty().add(wo.getScrapQty())) >= 0;
    }

    private MesWoMaterial self(MesWorkOrder wo) {
        return materialMapper.selectOne(Wrappers.<MesWoMaterial>lambdaQuery().eq(MesWoMaterial::getWoId, wo.getId())
                .eq(MesWoMaterial::getMaterialId, wo.getMaterialId()));
    }

    /** 旧版从返工单拆出的普通草稿：重新保存且产品与返工单一致时，可以恢复为返工工单 */
    boolean restorable(Set<Long> roots, MesWorkOrder wo, Long materialId) {
        return wo.getWoType() != WorkOrderType.REWORK && wo.getSource() == WorkOrderSource.SPLIT && !roots.isEmpty()
                && orderMapper.selectByIds(roots).stream().anyMatch(r -> r.getMaterialId().equals(materialId));
    }

    private List<MesWorkOrder> splitsOf(Collection<Long> parents) {
        return orderMapper.selectList(Wrappers.<MesWorkOrder>lambdaQuery().eq(MesWorkOrder::getSource, WorkOrderSource.SPLIT)
                .in(MesWorkOrder::getSourceWoId, parents));
    }

    /** 一张工单承担的返工数量：未结束的不超过计划领用返工产品的数量，已完工、关闭的不超过实际领用（扣除退料）的数量 */
    private BigDecimal assigned(MesWorkOrder wo, MesWorkOrder root, BigDecimal replacement, boolean regenerated) {
        if (wo.getWoType() != WorkOrderType.REWORK || root != null && !root.getMaterialId().equals(wo.getMaterialId())) {
            return BigDecimal.ZERO;
        }
        BigDecimal qty = replacement != null ? replacement
                : wo.getStatus() == WorkOrderStatus.CLOSED ? wo.getFinishedQty().add(wo.getScrapQty()) : wo.getQty();
        if (qty.signum() <= 0 || replacement != null && regenerated) {
            return qty.max(BigDecimal.ZERO);
        }
        MesWoMaterial self = self(wo);
        if (self == null) {
            return BigDecimal.ZERO;
        }
        boolean ended = wo.getStatus() == WorkOrderStatus.CLOSED || wo.getStatus() == WorkOrderStatus.COMPLETED;
        // 每件返工领用一件产品，单位用量随替代料切换减少
        BigDecimal covered = ended ? self.getIssuedQty() : qty.multiply(self.getUnitQty()).setScale(4, RoundingMode.HALF_UP);
        return qty.min(covered);
    }
}
