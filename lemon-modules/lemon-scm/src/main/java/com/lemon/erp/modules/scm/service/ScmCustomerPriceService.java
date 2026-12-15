package com.lemon.erp.modules.scm.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.framework.data.DetailLines;
import com.lemon.erp.framework.excel.ImportExecutor;
import com.lemon.erp.framework.excel.ImportRequest;
import com.lemon.erp.framework.excel.ImportResult;
import com.lemon.erp.modules.scm.dto.CustomerPriceImportRow;
import com.lemon.erp.modules.scm.entity.ScmCustomer;
import com.lemon.erp.modules.scm.entity.ScmCustomerPrice;
import com.lemon.erp.modules.scm.mapper.ScmCustomerPriceMapper;
import com.lemon.erp.modules.scm.model.PriceValidity;
import com.lemon.erp.modules.wms.entity.WmsMaterial;
import com.lemon.erp.modules.wms.service.WmsMaterialService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.Objects;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 客户执行价：客户 × 物料的含税单价，开单默认价最优先。可设置有效期（开始、结束日期，为空表示不限），
 * 同一客户同一物料可有多段不重叠的价格；开单按单据日期取当天有效的一段，到期后自动不再取用（已开的单据不受影响）
 */
@Service
@RequiredArgsConstructor
public class ScmCustomerPriceService {

    private static final int REMARK_MAX = 255;

    /** 导出的最多行数 */
    public static final int EXPORT_LIMIT = 50000;

    private final ScmCustomerPriceMapper priceMapper;
    private final ScmCustomerService customerService;
    private final WmsMaterialService materialService;
    private final ImportExecutor importExecutor;

    /** 客户的执行价（按物料编码、开始日期排序），带有效状态 */
    public List<ScmCustomerPrice> list(Long customerId) {
        customerService.get(customerId);
        List<ScmCustomerPrice> rows = priceMapper.selectByCustomer(customerId);
        LocalDate today = LocalDate.now();
        rows.forEach(r -> r.setValidity(PriceValidity.of(r.getBeginDate(), r.getEndDate(), today)));
        return rows;
    }

    /** 客户对这些物料今天有效的执行价 */
    public Map<Long, ScmCustomerPrice> ofMaterials(Long customerId, Collection<Long> materialIds) {
        return ofMaterials(customerId, materialIds, LocalDate.now());
    }

    /**
     * 客户对这些物料在某天有效的执行价，物料 ID → 执行价（价格段不重叠，同一天最多一段；万一有多段取开始日期最晚的）
     *
     * @param date 单据日期，为空取今天
     */
    public Map<Long, ScmCustomerPrice> ofMaterials(Long customerId, Collection<Long> materialIds, LocalDate date) {
        if (customerId == null || materialIds.isEmpty()) {
            return Map.of();
        }
        LocalDate day = date == null ? LocalDate.now() : date;
        return priceMapper.selectList(Wrappers.<ScmCustomerPrice>lambdaQuery().eq(ScmCustomerPrice::getCustomerId, customerId)
                        .in(ScmCustomerPrice::getMaterialId, materialIds)
                        .and(w -> w.isNull(ScmCustomerPrice::getBeginDate).or().le(ScmCustomerPrice::getBeginDate, day))
                        .and(w -> w.isNull(ScmCustomerPrice::getEndDate).or().ge(ScmCustomerPrice::getEndDate, day))).stream()
                .collect(Collectors.toMap(ScmCustomerPrice::getMaterialId, Function.identity(), ScmCustomerPriceService::later));
    }

    private static ScmCustomerPrice later(ScmCustomerPrice a, ScmCustomerPrice b) {
        if (a.getBeginDate() == null) {
            return b;
        }
        return b.getBeginDate() != null && b.getBeginDate().isAfter(a.getBeginDate()) ? b : a;
    }

    /** 整体替换客户的执行价：同一物料的多段价格不能重叠 */
    @Transactional
    public void save(Long customerId, List<ScmCustomerPrice> rows) {
        customerService.get(customerId);
        Map<Long, WmsMaterial> materials = materialService.mapByIds(rows.stream().map(ScmCustomerPrice::getMaterialId)
                .filter(Objects::nonNull).toList());
        for (int i = 0; i < rows.size(); i++) {
            ScmCustomerPrice r = rows.get(i);
            WmsMaterial m = r.getMaterialId() == null ? null : materials.get(r.getMaterialId());
            if (m == null) {
                throw new BizException("scm.error.customerPriceMaterialRequired", i + 1);
            }
            if (r.getPrice() == null || r.getPrice().signum() < 0) {
                throw new BizException("scm.error.customerPriceInvalid", m.getCode());
            }
            if (r.getTaxRate() != null && (r.getTaxRate().signum() < 0 || r.getTaxRate().compareTo(BigDecimal.valueOf(100)) > 0)) {
                throw new BizException("scm.error.customerPriceTaxInvalid", m.getCode());
            }
            r.setId(null);
            r.setPrice(r.getPrice().setScale(4, RoundingMode.HALF_UP));
            r.setRemark(StringUtils.hasText(r.getRemark()) ? r.getRemark().trim() : null);
            if (r.getRemark() != null && r.getRemark().length() > REMARK_MAX) {
                r.setRemark(r.getRemark().substring(0, REMARK_MAX));
            }
            checkDates(m.getCode(), r.getBeginDate(), r.getEndDate());
        }
        Map<Long, List<ScmCustomerPrice>> byMaterial = rows.stream().collect(Collectors.groupingBy(ScmCustomerPrice::getMaterialId));
        byMaterial.forEach((materialId, list) -> checkOverlap(materials.get(materialId).getCode(), list));
        DetailLines.replace(priceMapper, ScmCustomerPrice::getCustomerId, customerId, rows, ScmCustomerPrice::setCustomerId,
                priceMapper::insertBatch);
    }

    /**
     * 导出执行价（含客户、物料编码名称），按客户编码、物料编码排序，最多 {@link #EXPORT_LIMIT} 行
     *
     * @param customerId 只导出该客户，为空导出全部客户
     * @param keyword    客户编码 / 名称，模糊匹配
     */
    public List<ScmCustomerPrice> export(Long customerId, String keyword) {
        if (customerId != null) {
            customerService.get(customerId);
        }
        return priceMapper.selectExport(customerId, StringUtils.hasText(keyword) ? keyword.trim() : null, EXPORT_LIMIT);
    }

    /**
     * Excel 导入：按 客户编码 × 物料编码 × 开始日期 新增或更新执行价（文件中没有的执行价不变，删除在「执行价」中操作）。
     * 逐行校验，任何一行出错整批不导入；同一文件中同一客户、物料、开始日期重复，或与已有价格段重叠时报错
     */
    public ImportResult importRows(ImportRequest<CustomerPriceImportRow> req) {
        Map<String, ScmCustomer> customers = new HashMap<>();
        Set<String> materialCodes = new HashSet<>();
        req.rows().forEach(r -> {
            if (r != null && r.data() != null && StringUtils.hasText(r.data().materialCode())) {
                materialCodes.add(r.data().materialCode().trim());
            }
        });
        Map<String, WmsMaterial> materials = materialService.mapByCodes(materialCodes);
        Set<String> seen = new HashSet<>();
        return importExecutor.run(req, row -> {
            String customerCode = row.customerCode().trim();
            String materialCode = row.materialCode().trim();
            ScmCustomer customer = customers.computeIfAbsent(customerCode, customerService::findByCode);
            if (customer == null) {
                throw new BizException("scm.error.customerPriceCustomerNotFound", customerCode);
            }
            WmsMaterial m = materials.get(materialCode);
            if (m == null) {
                throw new BizException("scm.error.customerPriceMaterialNotFound", materialCode);
            }
            if (!seen.add(customer.getId() + "|" + m.getId() + "|" + row.beginDate())) {
                throw new BizException("scm.error.customerPriceImportDuplicate", customerCode, materialCode);
            }
            checkDates(materialCode, row.beginDate(), row.endDate());
            upsert(customer.getId(), m.getId(), row);
            checkOverlap(materialCode, priceMapper.selectList(Wrappers.<ScmCustomerPrice>lambdaQuery()
                    .eq(ScmCustomerPrice::getCustomerId, customer.getId()).eq(ScmCustomerPrice::getMaterialId, m.getId())));
        });
    }

    /** 新增或更新一段执行价（按开始日期匹配，税率、备注、结束日期为空时清空） */
    private void upsert(Long customerId, Long materialId, CustomerPriceImportRow row) {
        String r = StringUtils.hasText(row.remark()) ? row.remark().trim() : null;
        BigDecimal p = row.price().setScale(4, RoundingMode.HALF_UP);
        ScmCustomerPrice exist = priceMapper.selectList(Wrappers.<ScmCustomerPrice>lambdaQuery()
                        .eq(ScmCustomerPrice::getCustomerId, customerId).eq(ScmCustomerPrice::getMaterialId, materialId)).stream()
                .filter(x -> Objects.equals(x.getBeginDate(), row.beginDate())).findFirst().orElse(null);
        if (exist == null) {
            ScmCustomerPrice n = new ScmCustomerPrice();
            n.setCustomerId(customerId);
            n.setMaterialId(materialId);
            n.setPrice(p);
            n.setTaxRate(row.taxRate());
            n.setRemark(r);
            n.setBeginDate(row.beginDate());
            n.setEndDate(row.endDate());
            priceMapper.insert(n);
        } else {
            priceMapper.update(Wrappers.<ScmCustomerPrice>lambdaUpdate()
                    .set(ScmCustomerPrice::getPrice, p)
                    .set(ScmCustomerPrice::getTaxRate, row.taxRate())
                    .set(ScmCustomerPrice::getRemark, r)
                    .set(ScmCustomerPrice::getEndDate, row.endDate())
                    .set(ScmCustomerPrice::getUpdateTime, LocalDateTime.now())
                    .eq(ScmCustomerPrice::getId, exist.getId()));
        }
    }

    /** 开始日期不能晚于结束日期 */
    private static void checkDates(String materialCode, LocalDate begin, LocalDate end) {
        if (begin != null && end != null && begin.isAfter(end)) {
            throw new BizException("scm.error.customerPriceDateRange", materialCode);
        }
    }

    /** 同一客户同一物料的价格段不能重叠（开始为空视为最早，结束为空视为长期） */
    static void checkOverlap(String materialCode, List<ScmCustomerPrice> list) {
        List<ScmCustomerPrice> sorted = list.stream().sorted(Comparator.comparing(ScmCustomerPrice::getBeginDate,
                Comparator.nullsFirst(Comparator.naturalOrder()))).toList();
        for (int i = 1; i < sorted.size(); i++) {
            ScmCustomerPrice prev = sorted.get(i - 1);
            ScmCustomerPrice cur = sorted.get(i);
            if (prev.getEndDate() == null || cur.getBeginDate() == null || !prev.getEndDate().isBefore(cur.getBeginDate())) {
                throw new BizException("scm.error.customerPriceOverlap", materialCode, period(prev), period(cur));
            }
        }
    }

    private static String period(ScmCustomerPrice p) {
        return (p.getBeginDate() == null ? "-" : p.getBeginDate().toString()) + " ~ " + (p.getEndDate() == null ? "-" : p.getEndDate().toString());
    }
}
