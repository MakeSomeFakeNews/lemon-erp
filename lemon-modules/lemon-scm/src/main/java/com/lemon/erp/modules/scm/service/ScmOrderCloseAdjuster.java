package com.lemon.erp.modules.scm.service;

import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.framework.company.CompanyProfileProvider;
import com.lemon.erp.framework.finance.BaseCurrencyProvider;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.modules.scm.dto.TradePosting;
import com.lemon.erp.modules.scm.entity.ScmOrder;
import com.lemon.erp.modules.scm.entity.ScmOrderItem;
import com.lemon.erp.modules.scm.event.OrderCloseAdjustedEvent;
import com.lemon.erp.modules.scm.mapper.ScmOrderItemMapper;
import com.lemon.erp.modules.scm.mapper.ScmOrderMapper;
import com.lemon.erp.modules.scm.mapper.ScmTradeDocItemMapper;
import com.lemon.erp.modules.scm.model.OrderKind;
import com.lemon.erp.modules.scm.model.TradeKind;
import com.lemon.erp.modules.wms.model.StockBizType;
import com.lemon.erp.modules.wms.service.StockCostService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static com.lemon.erp.modules.scm.model.ScmConstants.tax;

/**
 * 订单关闭时的尾差调整（见 {@link OrderLineAmounts#closeAdjust}）：在关闭的事务中按行计算差额，计入已出入库金额
 * （之后的退货按调整后的金额计算）和 close_adjust，发布 {@link OrderCloseAdjustedEvent} 由财务生成应收 / 应付调整单；
 * 采购订单的差额（本位币；一般纳税人不含税，小规模纳税人进项税额计入成本取含税，与入库、退货一致）同时追加到该行最近一张采购入库单的实时库存成本（物料已没有库存时不追加）
 */
@Component
@RequiredArgsConstructor
public class ScmOrderCloseAdjuster {

    private final BaseCurrencyProvider baseCurrency;
    private final CompanyProfileProvider companyProfile;
    private final ScmOrderMapper orderMapper;
    private final ScmOrderItemMapper itemMapper;
    private final ScmTradeDocItemMapper tradeItemMapper;
    private final StockCostService stockCostService;
    private final ApplicationEventPublisher eventPublisher;

    /** @param order 已锁定并改为已关闭的订单 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void adjust(ScmOrder order) {
        BigDecimal rate = order.getExchangeRate() == null ? BigDecimal.ONE : order.getExchangeRate();
        BigDecimal totalFc = BigDecimal.ZERO;
        BigDecimal total = BigDecimal.ZERO;
        BigDecimal totalTax = BigDecimal.ZERO;
        boolean taxInCost = order.getKind() == OrderKind.PURCHASE && companyProfile.smallScale();
        Map<Long, BigDecimal> costByItem = new LinkedHashMap<>();
        Map<Long, Long> materialByItem = new HashMap<>();
        List<TradePosting> postings = tradeItemMapper.selectPostings(order.getId());
        Map<Long, TradeReturnBalance> balances = TradeReturnBalance.of(postings, rate);
        Map<Long, List<TradePosting>> byItem = postings.stream().collect(Collectors.groupingBy(TradePosting::orderItemId));
        for (ScmOrderItem item : itemMapper.selectForUpdate(order.getId())) {
            item.requireReturnShareVerified();
            BigDecimal diff = OrderLineAmounts.closeAdjust(item, item.getPricingBaseQty() != null,
                    OrderLineAmounts.baseRefunded(item, byItem.getOrDefault(item.getId(), List.of())));
            if (diff.signum() == 0) {
                continue;
            }
            BigDecimal base = rate.compareTo(BigDecimal.ONE) == 0 ? diff : diff.multiply(rate).setScale(2, RoundingMode.HALF_UP);
            BigDecimal t = tax(base, item.getTaxRate());
            TradeReturnBalance balance = balances.get(item.getId());
            if (balance != null) {
                TradeReturnBalance.Adjustment adjustment = balance.adjustment(diff, item.getTaxRate());
                diff = adjustment.original();
                base = adjustment.base();
                t = adjustment.tax();
            }
            if (diff.signum() == 0 && base.signum() == 0) {
                continue;
            }
            if (itemMapper.addCloseAdjust(item.getId(), diff, base, base.subtract(t)) != 1) {
                throw new BizException("scm.error.orderAmountsInconsistent", order.getOrderNo());
            }
            totalFc = totalFc.add(diff);
            total = total.add(base);
            totalTax = totalTax.add(t);
            costByItem.put(item.getId(), taxInCost ? base : base.subtract(t));
            materialByItem.put(item.getId(), item.getMaterialId());
        }
        if (costByItem.isEmpty()) {
            return;
        }
        orderMapper.update(Wrappers.<ScmOrder>lambdaUpdate().set(ScmOrder::getCloseAdjust, totalFc)
                .set(ScmOrder::getUpdateTime, LocalDateTime.now()).eq(ScmOrder::getId, order.getId()));
        if (order.getKind() == OrderKind.PURCHASE) {
            addPurchaseCost(costByItem, materialByItem);
        }
        if (total.signum() != 0 || totalFc.signum() != 0 || totalTax.signum() != 0) {
            eventPublisher.publishEvent(new OrderCloseAdjustedEvent(order.getKind(), order.getId(), order.getOrderNo(), order.getPartnerId(),
                    LocalDate.now(), total, totalTax, order.getCurrency() == null ? baseCurrency.code() : order.getCurrency(), rate, totalFc));
        }
    }

    /** 采购的尾差追加到各行最近一张采购入库单的成本；冲减时每张入库单最多减到零，余额依次冲减更早的入库单 */
    private void addPurchaseCost(Map<Long, BigDecimal> costByItem, Map<Long, Long> materialByItem) {
        Map<Long, List<Long>> docs = new HashMap<>();
        for (Map<String, Object> row : tradeItemMapper.selectWmsDocs(costByItem.keySet(), TradeKind.PURCHASE_IN)) {
            docs.computeIfAbsent(((Number) row.get("orderItemId")).longValue(), k -> new ArrayList<>()).add(((Number) row.get("wmsDocId")).longValue());
        }
        // 与出入库一致，按物料顺序锁定成本
        List<Long> items = costByItem.keySet().stream().sorted(Comparator.comparing(materialByItem::get)).toList();
        for (Long item : items) {
            Long material = materialByItem.get(item);
            BigDecimal left = costByItem.get(item);
            for (Long docId : docs.getOrDefault(item, List.of())) {
                if (left.signum() == 0) {
                    break;
                }
                BigDecimal applied = stockCostService.addCost(StockBizType.IN, docId, Map.of(material, left)).getOrDefault(material, BigDecimal.ZERO);
                if (left.signum() > 0) {
                    break;
                }
                left = left.subtract(applied);
            }
        }
    }
}
