package com.lemon.erp.modules.mes.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lemon.erp.common.enums.EnableStatus;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.result.PageResult;
import com.lemon.erp.modules.mes.dto.InspectionItemRequest;
import com.lemon.erp.modules.mes.dto.QmsRequests;
import com.lemon.erp.modules.mes.dto.QmsViews;
import com.lemon.erp.modules.mes.entity.QmsInspectionPlan;
import com.lemon.erp.modules.mes.entity.QmsInspectionPlanItem;
import com.lemon.erp.modules.mes.mapper.QmsInspectionPlanItemMapper;
import com.lemon.erp.modules.mes.mapper.QmsInspectionPlanMapper;
import com.lemon.erp.modules.mes.model.ItemMethod;
import com.lemon.erp.modules.mes.model.QcType;
import com.lemon.erp.modules.mes.model.SamplingMode;
import com.lemon.erp.modules.mes.quality.AqlSampling;
import com.lemon.erp.modules.wms.service.WmsMaterialService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 检验方案：按物料（优先）或物料分类定义检验项目与抽样方式（全检 / 固定数量 / AQL）
 */
@Service
@RequiredArgsConstructor
public class QmsPlanService {

    private final QmsInspectionPlanMapper planMapper;
    private final QmsInspectionPlanItemMapper itemMapper;
    private final WmsMaterialService materialService;

    public PageResult<QmsInspectionPlan> page(long current, long size, QcType type, String keyword) {
        Page<QmsInspectionPlan> page = Page.of(current, size);
        planMapper.selectPageList(page, type, keyword);
        return PageResult.of(page);
    }

    @Transactional(readOnly = true)
    public QmsInspectionPlan detail(Long id) {
        QmsInspectionPlan plan = id == null ? null : planMapper.selectDetail(id);
        if (plan == null) {
            throw new BizException("mes.error.inspectionPlanDoesNotExist");
        }
        plan.setItems(items(id));
        return plan;
    }

    public List<QmsInspectionPlanItem> items(Long planId) {
        return itemMapper.selectList(Wrappers.<QmsInspectionPlanItem>lambdaQuery()
                .eq(QmsInspectionPlanItem::getPlanId, planId).orderByAsc(QmsInspectionPlanItem::getSeq));
    }

    @Transactional
    public Long create(QmsRequests.Plan req) {
        QmsInspectionPlan plan = toEntity(req);
        planMapper.insert(plan);
        saveItems(plan.getId(), req.items());
        return plan.getId();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void update(Long id, QmsRequests.Plan req) {
        QmsInspectionPlan old = planMapper.selectForUpdate(id);
        if (old == null) {
            throw new BizException("mes.error.inspectionPlanDoesNotExist");
        }
        // 旧客户端没有编辑版本，只能修改初始方案。规则版本不能代表改名、重排等编辑。
        long expected = req.editRevision() == null ? 0L : req.editRevision();
        if (old.getEditRevision() != expected || (req.revision() != null && !req.revision().equals(old.getRevision()))
                || (req.editRevision() == null && old.getRevision() != 0L)) {
            throw new BizException("mes.error.planEditConflict");
        }
        QmsInspectionPlan plan = toEntity(req);
        plan.setEditRevision(expected + 1);
        boolean changed = saveItems(id, req.items()) || !sameRules(old, plan);
        plan.setRevision(old.getRevision() + (changed ? 1 : 0));
        int updated = planMapper.update(plan, Wrappers.<QmsInspectionPlan>lambdaUpdate()
                .eq(QmsInspectionPlan::getId, id).eq(QmsInspectionPlan::getEditRevision, expected));
        if (updated != 1) {
            throw new BizException("mes.error.planEditConflict");
        }
    }

    private static boolean sameRules(QmsInspectionPlan a, QmsInspectionPlan b) {
        return a.getInspType() == b.getInspType() && a.getStatus() == b.getStatus()
                && Objects.equals(a.getMaterialId(), b.getMaterialId()) && Objects.equals(a.getMaterialCategory(), b.getMaterialCategory())
                && a.getSamplingMode() == b.getSamplingMode() && sameNumber(a.getFixedQty(), b.getFixedQty())
                && Objects.equals(a.getAcceptQty(), b.getAcceptQty()) && sameNumber(a.getAql(), b.getAql())
                && a.getInspectionLevel() == b.getInspectionLevel();
    }

    private static boolean sameNumber(BigDecimal a, BigDecimal b) {
        return a == null ? b == null : b != null && a.compareTo(b) == 0;
    }

    private static String optional(String s) {
        return StringUtils.hasText(s) ? s.trim() : null;
    }

    private static boolean sameItem(QmsInspectionPlanItem a, QmsInspectionPlanItem b) {
        return a.getMethod() == b.getMethod() && Objects.equals(a.getName(), b.getName())
                && Objects.equals(optional(a.getStandard()), optional(b.getStandard()))
                && Objects.equals(optional(a.getUnit()), optional(b.getUnit()))
                && Objects.equals(a.getCritical(), b.getCritical()) && sameNumber(a.getTarget(), b.getTarget())
                && sameNumber(a.getLowerLimit(), b.getLowerLimit()) && sameNumber(a.getUpperLimit(), b.getUpperLimit());
    }

    /** 删除方案：已使用该方案的检验单保留逐项结果，不受影响 */
    @Transactional
    public void delete(List<Long> ids) {
        planMapper.deleteByIds(ids);
        itemMapper.delete(Wrappers.<QmsInspectionPlanItem>lambdaQuery().in(QmsInspectionPlanItem::getPlanId, ids));
    }

    /**
     * 匹配检验方案并计算抽样：物料方案优先，其次物料分类方案；没有方案返回 null
     *
     * @param lotQty 送检数量（批量）
     */
    public QmsViews.PlanMatch match(QcType type, Long materialId, BigDecimal lotQty) {
        QmsInspectionPlan plan = planMapper.selectMatch(type, materialId);
        if (plan == null) {
            return null;
        }
        if (plan.getSamplingMode() == SamplingMode.FIXED && plan.getFixedQty() != null
                && plan.getFixedQty().stripTrailingZeros().scale() > 0 && materialService.get(materialId).isSerialManaged()) {
            throw new BizException("mes.error.productSerialNumberManagedQuantityMust");
        }
        plan.setItems(items(plan.getId()));
        return sampling(plan, lotQty);
    }

    /** 按方案和批量计算抽样数量、Ac / Re */
    public QmsViews.PlanMatch sampling(QmsInspectionPlan plan, BigDecimal lotQty) {
        if (lotQty == null || lotQty.signum() <= 0) {
            throw new BizException("mes.valid.enterLotQuantity");
        }
        return switch (plan.getSamplingMode()) {
            case FULL -> new QmsViews.PlanMatch(plan, lotQty, null, 0, 1);
            case FIXED -> {
                int configured = fixedAcceptance(plan.getFixedQty(), plan.getAcceptQty());
                BigDecimal sample = plan.getFixedQty().min(lotQty);
                // 小批量转全检时，不能让整批不合格仍低于拒收阈值。
                int ac = (int) Math.min(configured, sampleCount(sample) - 1L);
                yield new QmsViews.PlanMatch(plan, sample, null, ac, Math.addExact(ac, 1));
            }
            case AQL -> {
                long lot = lotQty.setScale(0, RoundingMode.CEILING).longValue();
                if (lot < 2) {
                    yield new QmsViews.PlanMatch(plan, lotQty, null, 0, 1);
                }
                AqlSampling.Plan p = AqlSampling.plan(lot, plan.getInspectionLevel(), plan.getAql());
                BigDecimal sample = BigDecimal.valueOf(p.sampleSize());
                if (sample.compareTo(lotQty) <= 0) {
                    yield new QmsViews.PlanMatch(plan, sample, p.code(), p.accept(), p.reject());
                }
                // 带小数的批量查表时进位，实际取样不超过送检数量，允收数相应收紧到至少有一件可判退
                int ac = (int) Math.min(p.accept(), sampleCount(lotQty) - 1L);
                yield new QmsViews.PlanMatch(plan, lotQty, p.code(), ac, ac + 1);
            }
        };
    }

    /** 保存、匹配和确认共用边界。拒收数按 Ac + 1 存入整数列。 */
    private static int fixedAcceptance(BigDecimal qty, Integer acceptQty) {
        if (qty == null || qty.signum() <= 0 || qty.scale() > 4 || qty.precision() - qty.scale() > 14) {
            throw new BizException("mes.valid.fixedSamplePrecision");
        }
        int ac = acceptQty == null ? 0 : acceptQty;
        if (ac < 0 || ac == Integer.MAX_VALUE || ac > sampleCount(qty) - 1L) {
            throw new BizException("mes.valid.invalidAcceptanceNumber");
        }
        return ac;
    }

    /** 每个定量项目最多录入 {@link InspectionItemRequest#MAX_MEASURED} 个实测值，允收数达到该值时全部超差也无法判退 */
    static void requireRejectable(int acceptQty) {
        if (acceptQty >= InspectionItemRequest.MAX_MEASURED) {
            throw new BizException("mes.valid.acceptanceExceedsMeasured", InspectionItemRequest.MAX_MEASURED - 1);
        }
    }

    /** 按件计数的样本数：送检、抽样数量带小数（如按重量）时按整件向下取，不足一件的按一件 */
    static long sampleCount(BigDecimal sampleQty) {
        return Math.max(1L, sampleQty.longValue());
    }

    private QmsInspectionPlan toEntity(QmsRequests.Plan req) {
        boolean byMaterial = req.materialId() != null;
        if (byMaterial == StringUtils.hasText(req.materialCategory())) {
            throw new BizException("mes.error.selectApplicableMaterialMaterialCategoryOne");
        }
        boolean serial = byMaterial && materialService.get(req.materialId()).isSerialManaged();
        QmsInspectionPlan plan = new QmsInspectionPlan();
        plan.setName(req.name().trim());
        plan.setInspType(req.inspType());
        plan.setMaterialId(req.materialId());
        plan.setMaterialCategory(byMaterial ? null : req.materialCategory());
        plan.setSamplingMode(req.samplingMode());
        if (req.samplingMode() == SamplingMode.FIXED) {
            if (req.fixedQty() == null) {
                throw new BizException("mes.error.enterFixedSampleQuantity");
            }
            if (serial && req.fixedQty().stripTrailingZeros().scale() > 0) {
                throw new BizException("mes.error.productSerialNumberManagedQuantityMust");
            }
            plan.setFixedQty(req.fixedQty());
            plan.setAcceptQty(fixedAcceptance(req.fixedQty(), req.acceptQty()));
            if (req.items().stream().anyMatch(i -> i.method() == ItemMethod.QUANTITATIVE)) {
                requireRejectable(plan.getAcceptQty());
            }
        } else if (req.samplingMode() == SamplingMode.AQL) {
            if (req.aql() == null || req.inspectionLevel() == null) {
                throw new BizException("mes.error.enterAqlInspectionLevel");
            }
            // 校验 AQL 在表中
            AqlSampling.plan(100, req.inspectionLevel(), req.aql());
            plan.setAql(req.aql());
            plan.setInspectionLevel(req.inspectionLevel());
        }
        plan.setStatus(req.status() == null ? EnableStatus.ENABLED : req.status());
        plan.setRemark(req.remark());
        return plan;
    }

    /** 项目定义不变就保留主键。不同定义使用新主键，旧草稿和 SPC 不会误用另一套标准 */
    private boolean saveItems(Long planId, List<QmsRequests.PlanItem> reqs) {
        List<QmsInspectionPlanItem> removed = new ArrayList<>(items(planId));
        List<QmsInspectionPlanItem> added = new ArrayList<>();
        int seq = 1;
        for (QmsRequests.PlanItem r : reqs) {
            boolean quantitative = r.method() == ItemMethod.QUANTITATIVE;
            if (quantitative && r.lowerLimit() == null && r.upperLimit() == null) {
                throw new BizException("mes.error.enterUpperLowerLimitQuantitativeItem", r.name());
            }
            if (quantitative && r.lowerLimit() != null && r.upperLimit() != null && r.lowerLimit().compareTo(r.upperLimit()) > 0) {
                throw new BizException("mes.error.lowerLimitItemCannotGreaterUpper", r.name());
            }
            QmsInspectionPlanItem item = new QmsInspectionPlanItem();
            item.setSeq(seq++);
            item.setName(r.name().trim());
            item.setMethod(r.method());
            item.setStandard(r.standard());
            item.setTarget(quantitative ? r.target() : null);
            item.setLowerLimit(quantitative ? r.lowerLimit() : null);
            item.setUpperLimit(quantitative ? r.upperLimit() : null);
            item.setUnit(r.unit());
            item.setCritical(Boolean.TRUE.equals(r.critical()) ? 1 : 0);
            QmsInspectionPlanItem old = removed.stream().filter(x -> sameItem(x, item)).findFirst().orElse(null);
            if (old == null) {
                item.setPlanId(planId);
                added.add(item);
            } else {
                removed.remove(old);
                if (!old.getSeq().equals(item.getSeq())) {
                    itemMapper.update(Wrappers.<QmsInspectionPlanItem>lambdaUpdate().set(QmsInspectionPlanItem::getSeq, item.getSeq())
                            .eq(QmsInspectionPlanItem::getId, old.getId()));
                }
            }
        }
        if (!removed.isEmpty()) {
            itemMapper.deleteByIds(removed.stream().map(QmsInspectionPlanItem::getId).toList());
        }
        if (!added.isEmpty()) {
            itemMapper.insertBatch(added);
        }
        return !removed.isEmpty() || !added.isEmpty();
    }
}
