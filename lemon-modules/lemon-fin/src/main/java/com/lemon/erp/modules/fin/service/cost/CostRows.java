package com.lemon.erp.modules.fin.service.cost;

import com.lemon.erp.modules.mes.model.WoDocKind;
import com.lemon.erp.modules.mes.model.WorkOrderStatus;
import com.lemon.erp.modules.scm.model.TradeKind;
import com.lemon.erp.modules.wms.model.AssemblyKind;
import com.lemon.erp.modules.wms.model.CostMethod;
import com.lemon.erp.modules.wms.model.StockBizType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 成本核算的取数结果（{@link CostSourceLoader} 把查询结果转为这些强类型的行）与中间汇总值。
 * 数量、金额为空时按 0
 */
public final class CostRows {

    private CostRows() {
    }

    /** 数量与金额 */
    public record QtyAmount(BigDecimal qty, BigDecimal amount) {
        public static final QtyAmount ZERO = new QtyAmount(BigDecimal.ZERO, BigDecimal.ZERO);
    }

    /** 本期库存流水合计，采购及采购退货数量用于和交易单据逐项核对 */
    public record StockSums(BigDecimal inQty, BigDecimal outQty, BigDecimal salesOut, BigDecimal salesReturn,
                            BigDecimal purchaseIn, BigDecimal purchaseReturn) {
        public static final StockSums ZERO = new StockSums(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO);
    }

    /** 工单中某物料本期的领料（含补料）、退料、完工数量 */
    public record WoDocQty(BigDecimal issue, BigDecimal returned, BigDecimal finished) {
        public static final WoDocQty ZERO = new WoDocQty(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
    }

    /** 工单本期报工：工时、按费率计算的人工、制造费用 */
    public record WoReport(BigDecimal hours, BigDecimal labor, BigDecimal overhead, BigDecimal outsource) {

        /** 没有工序委外 */
        public WoReport(BigDecimal hours, BigDecimal labor, BigDecimal overhead) {
            this(hours, labor, overhead, BigDecimal.ZERO);
        }

        public static final WoReport ZERO = new WoReport(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
    }

    /** 物料资料中成本核算用到的部分 */
    public record CostMaterial(Long id, String code, String name, String category, CostMethod costMethod) {
    }

    /**
     * 库存流水按物料、业务类型的汇总
     *
     * @param bizType 入库单为入库类型、出库单为出库类型的名称，盘点为 CHECK
     */
    public record StockMovement(Long materialId, String bizType, BigDecimal inQty, BigDecimal outQty) {
        public boolean is(Enum<?>... types) {
            return bizTypeIs(bizType, List.of(types));
        }
    }

    /** 填写了收发类别的出入库数量 */
    public record IoCategoryMovement(Long materialId, StockBizType kind, String ioCategory, BigDecimal qty) {
    }

    /** 采购入库 / 退货、销售出库 / 退货按物料、种类的数量和不含税金额 */
    public record TradeSum(Long materialId, TradeKind kind, BigDecimal qty, BigDecimal net) {
    }

    /** 工单单据按工单、物料、种类汇总的数量 */
    public record WoDocSum(Long woId, Long materialId, WoDocKind kind, BigDecimal qty) {
    }

    /** 工单报工汇总 */
    public record ReportCost(Long woId, WoReport report) {
    }

    /**
     * 工单基本信息
     *
     * @param qty            应完工数量 = 期末工单计划数量 − 截至期末的有效报工报废数量
     * @param finishedBefore 期初之前累计完工数量
     * @param closeDate      关闭日期（未关闭为空）
     */
    public record WorkOrderInfo(Long id, Long materialId, BigDecimal qty, BigDecimal finishedBefore, WorkOrderStatus status,
                                LocalDate closeDate) {
    }

    /** 委外收货核销的用料：委外件、子件、数量 */
    public record OutsourceConsumption(Long productId, Long materialId, BigDecimal qty) {
    }

    /** 组装拆卸单的一行子件 */
    public record AssemblyRow(String assemblyNo, AssemblyKind kind, Long productId, BigDecimal qty, Long partId, BigDecimal partQty) {
    }

    /** 低值易耗品部门领用：物料、部门、费用科目、数量 */
    public record ConsumeRow(Long materialId, Long deptId, Long accountId, BigDecimal qty) {
    }

    /** 采购单据中一个订单行的数量和计入成本的金额 */
    public record TradePart(Long orderItemId, BigDecimal qty, BigDecimal net) {
    }

    /**
     * 工单某物料在期初之前的净领料
     *
     * @param amount    已计入工单的金额，有期间没有核算单价时为空
     * @param wipQty    其中仍在在产品中的数量，不含已随完工转出的
     * @param wipAmount 仍在在产品中的金额，amount 为空时为空
     */
    public record PriorIssue(BigDecimal qty, BigDecimal amount, BigDecimal wipQty, BigDecimal wipAmount) {
        PriorIssue(BigDecimal qty, BigDecimal amount) {
            this(qty, amount, qty, amount);
        }

        public static final PriorIssue ZERO = new PriorIssue(BigDecimal.ZERO, BigDecimal.ZERO);
    }

    /**
     * 移动加权平均、先进先出物料的一笔出入库（按单据 + 物料汇总）
     *
     * @param bizType  同 {@link StockMovement#bizType()}
     * @param docKind  出入库单的种类，盘点为空
     * @param sourceNo 来源单号（组装拆卸单号）
     * @param qty      入库为正、出库为负（红字单相反）
     * @param tradeQty 采购入库 / 退货单据中该物料的数量
     * @param tradeNet 采购入库 / 退货单据中该物料的不含税金额，不是采购单据时为空
     * @param woId      完工入库的工单
     * @param orderId   采购入库 / 退货的采购订单
     * @param issueWoId 领料、补料、退料的工单
     * @param projectId 项目领料的项目
     * @param parts     采购入库 / 退货中各订单行的数量、金额
     * @param ioCategory 其他出入库的收发类别，未填写时为空
     */
    public record CostEvent(Long materialId, LocalDate bizDate, String bizType, StockBizType docKind, String sourceNo,
                            BigDecimal qty, BigDecimal tradeQty, BigDecimal tradeNet, Long woId,
                            Long orderId, Long issueWoId, Long projectId, List<TradePart> parts, String ioCategory) {

        public CostEvent(Long materialId, LocalDate bizDate, String bizType, StockBizType docKind, String sourceNo,
                         BigDecimal qty, BigDecimal tradeQty, BigDecimal tradeNet, Long woId,
                         Long orderId, Long issueWoId, Long projectId, List<TradePart> parts) {
            this(materialId, bizDate, bizType, docKind, sourceNo, qty, tradeQty, tradeNet, woId, orderId, issueWoId, projectId, parts, null);
        }

        public CostEvent(Long materialId, LocalDate bizDate, String bizType, StockBizType docKind, String sourceNo,
                         BigDecimal qty, BigDecimal tradeQty, BigDecimal tradeNet, Long woId, Long orderId, Long issueWoId, Long projectId) {
            this(materialId, bizDate, bizType, docKind, sourceNo, qty, tradeQty, tradeNet, woId, orderId, issueWoId, projectId, List.of());
        }

        public CostEvent(Long materialId, LocalDate bizDate, String bizType, StockBizType docKind, String sourceNo,
                         BigDecimal qty, BigDecimal tradeQty, BigDecimal tradeNet, Long woId) {
            this(materialId, bizDate, bizType, docKind, sourceNo, qty, tradeQty, tradeNet, woId, null, null, null);
        }

        public boolean is(Enum<?>... types) {
            return bizTypeIs(bizType, List.of(types));
        }

        public boolean isAny(Collection<? extends Enum<?>> types) {
            return bizTypeIs(bizType, types);
        }

        /** 是否带有采购单据的金额 */
        public boolean hasTrade() {
            return tradeNet != null;
        }
    }

    /** 一张组装拆卸单：组装（assemble）时子件出库、成套件入库，拆卸相反；parts 按单据明细顺序 */
    public record Assembly(String no, boolean assemble, Long product, BigDecimal qty, Map<Long, BigDecimal> parts) {
    }

    /**
     * 出入库流水的业务类型是否为其中之一。
     * 同一流水查询中入库、出库类型混在一起（如生产领料与生产入库同名），只能按名称比较
     */
    static boolean bizTypeIs(String bizType, Collection<? extends Enum<?>> types) {
        for (Enum<?> type : types) {
            if (type.name().equals(bizType)) {
                return true;
            }
        }
        return false;
    }
}
