package com.lemon.erp.modules.scm.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.modules.scm.entity.ScmCustomer;
import com.lemon.erp.modules.scm.entity.ScmOrder;
import com.lemon.erp.modules.scm.entity.ScmSupplier;
import com.lemon.erp.modules.scm.entity.ScmTradeDoc;
import com.lemon.erp.modules.scm.entity.ScmTradeDocItem;
import com.lemon.erp.modules.scm.mapper.ScmCustomerMapper;
import com.lemon.erp.modules.scm.mapper.ScmSupplierMapper;
import com.lemon.erp.modules.scm.mapper.ScmTradeDocMapper;
import com.lemon.erp.modules.scm.model.OrderKind;
import com.lemon.erp.modules.scm.model.TradeKind;
import com.lemon.erp.modules.wms.dto.StockDocItemRequest;
import com.lemon.erp.modules.wms.dto.StockDocRequest;
import com.lemon.erp.modules.wms.model.MovingAverage;
import com.lemon.erp.modules.wms.service.StockCostService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 采购入库 / 退货、销售出库 / 退货生成仓库出入库单时，给库存变动带上成本单价、业务单价和往来单位（实时库存成本）：
 * <ul>
 *   <li>业务单价 = 行不含税金额（本位币，已含促销、返利、整单优惠的分摊）/ 数量</li>
 *   <li>采购入库的成本单价 = (行不含税金额 + 分摊的采购运费) / 数量；采购退货的成本单价 = 业务单价（退货按退货金额冲减库存成本，运费不退）</li>
 *   <li>小规模纳税人（taxInCost）的采购入库 / 退货：进项税额不能抵扣，成本按含税金额（行价税合计 + 分摊的运费）</li>
 *   <li>销售出库按当前均价出库；销售退货按该订单原销售出库的实际成本入库，没有时按当前均价</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class ScmStockCosts {

    private final ScmSupplierMapper supplierMapper;
    private final ScmCustomerMapper customerMapper;
    private final ScmTradeDocMapper docMapper;
    private final StockCostService costService;

    /** 同一条来源明细的业务单价、成本单价及实际成本金额 */
    public record Priced(StockDocRequest request, List<BigDecimal> amounts) {
    }

    /**
     * @param items     与 req.items() 一一对应（按顺序）
     * @param taxInCost 采购的进项税额计入成本（小规模纳税人）
     */
    public Priced enrich(TradeKind kind, ScmOrder order, List<ScmTradeDocItem> items, boolean taxInCost, StockDocRequest req) {
        Map<Long, StockCostService.CostSum> returnCosts = kind == TradeKind.SALES_RETURN ? returnCosts(order.getId()) : Map.of();
        List<BigDecimal> amounts = new ArrayList<>(items.size());
        List<StockDocItemRequest> enriched = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            ScmTradeDocItem item = items.get(i);
            BigDecimal bizPrice = netPrice(item);
            BigDecimal netCost = taxInCost ? item.getAmount() : item.getAmount().subtract(Decimals.nz(item.getTaxAmount()));
            BigDecimal cost = switch (kind) {
                case PURCHASE_IN -> netCost.add(Decimals.nz(item.getFreightShare()));
                case PURCHASE_RETURN -> netCost;
                case SALES_RETURN -> takeCost(returnCosts, item);
                case SALES_OUT -> null;
            };
            amounts.add(cost);
            BigDecimal unit = cost == null ? null : cost.divide(item.getQty(), MovingAverage.PRICE_SCALE, RoundingMode.HALF_UP);
            enriched.add(req.items().get(i).withCost(unit, bizPrice));
        }
        return new Priced(req.withItems(enriched).withPartner(order.getPartnerId(), partnerName(kind.getOrderKind(), order.getPartnerId())), amounts);
    }

    /** 行不含税单价（本位币）= (价税合计 − 税额) / 数量 */
    static BigDecimal netPrice(ScmTradeDocItem item) {
        if (item.getQty() == null || item.getQty().signum() == 0 || item.getAmount() == null) {
            return null;
        }
        BigDecimal tax = item.getTaxAmount() == null ? BigDecimal.ZERO : item.getTaxAmount();
        return item.getAmount().subtract(tax).divide(item.getQty(), MovingAverage.PRICE_SCALE, RoundingMode.HALF_UP);
    }

    /** 出库流水为负、退货入库为正。按订单物料配对历史两类流水，已退清的批次不再参与计价。 */
    private Map<Long, StockCostService.CostSum> returnCosts(Long orderId) {
        List<ScmTradeDoc> docs = docMapper.selectList(Wrappers.<ScmTradeDoc>lambdaQuery()
                .select(ScmTradeDoc::getWmsDocId, ScmTradeDoc::getKind)
                .eq(ScmTradeDoc::getOrderId, orderId)
                .in(ScmTradeDoc::getKind, TradeKind.SALES_OUT, TradeKind.SALES_RETURN));
        Map<Long, StockCostService.CostSum> balances = new HashMap<>();
        for (TradeKind kind : List.of(TradeKind.SALES_OUT, TradeKind.SALES_RETURN)) {
            List<Long> ids = docs.stream().filter(d -> d.getKind() == kind).map(ScmTradeDoc::getWmsDocId)
                    .filter(Objects::nonNull).toList();
            costService.docCosts(kind.getStockKind(), ids).forEach((id, cost) ->
                    balances.merge(id, new StockCostService.CostSum(cost.qty().negate(), cost.amount().negate()),
                            (a, b) -> new StockCostService.CostSum(a.qty().add(b.qty()), a.amount().add(b.amount()))));
        }
        return balances;
    }

    /** 同一物料的拆行依次冲销，最后一笔取剩余成本。直接退货无历史时仍按当前均价。 */
    private static BigDecimal takeCost(Map<Long, StockCostService.CostSum> balances, ScmTradeDocItem item) {
        Long id = item.getMaterialId();
        StockCostService.CostSum left = balances.get(id);
        if (left == null || left.qty().signum() <= 0) {
            return null;
        }
        BigDecimal amount = OrderLineAmounts.portion(left.amount(), item.getQty(), left.qty());
        balances.put(id, new StockCostService.CostSum(left.qty().subtract(item.getQty()), left.amount().subtract(amount)));
        return amount;
    }

    private String partnerName(OrderKind kind, Long partnerId) {
        if (partnerId == null) {
            return null;
        }
        if (kind == OrderKind.PURCHASE) {
            ScmSupplier s = supplierMapper.selectById(partnerId);
            return s == null ? null : s.getName();
        }
        ScmCustomer c = customerMapper.selectById(partnerId);
        return c == null ? null : c.getName();
    }
}
