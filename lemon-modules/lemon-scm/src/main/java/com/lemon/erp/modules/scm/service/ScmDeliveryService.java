package com.lemon.erp.modules.scm.service;

import org.springframework.beans.factory.ObjectProvider;
import com.lemon.erp.framework.quality.ShipmentInspection;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.result.PageResult;
import com.lemon.erp.framework.data.StatusTransitions;
import com.lemon.erp.framework.security.LoginUser;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.framework.security.datascope.DataPermission;
import com.lemon.erp.framework.security.datascope.DataPermissionRule;
import com.lemon.erp.framework.security.datascope.DataScopes;
import com.lemon.erp.modules.scm.dto.DeliveryRequest;
import com.lemon.erp.modules.scm.dto.DeliveryShipRequest;
import com.lemon.erp.modules.scm.dto.PickRequest;
import com.lemon.erp.modules.scm.dto.TradeDocItemRequest;
import com.lemon.erp.modules.scm.dto.TradeDocRequest;
import com.lemon.erp.modules.scm.entity.ScmDelivery;
import com.lemon.erp.modules.scm.entity.ScmDeliveryItem;
import com.lemon.erp.modules.scm.entity.ScmDeliveryPick;
import com.lemon.erp.modules.scm.entity.ScmOrder;
import com.lemon.erp.modules.scm.entity.ScmOrderItem;
import com.lemon.erp.modules.scm.mapper.ScmDeliveryItemMapper;
import com.lemon.erp.modules.scm.mapper.ScmDeliveryMapper;
import com.lemon.erp.modules.scm.mapper.ScmDeliveryPickMapper;
import com.lemon.erp.modules.scm.mapper.ScmOrderItemMapper;
import com.lemon.erp.modules.scm.model.DeliveryStatus;
import com.lemon.erp.modules.scm.model.OrderKind;
import com.lemon.erp.modules.scm.model.TradeKind;
import com.lemon.erp.modules.wms.service.DocNoService;
import com.lemon.erp.modules.wms.service.WmsStockQueryService;
import com.lemon.erp.modules.wms.service.WmsWarehouseService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.lemon.erp.modules.wms.model.WmsConstants.NO_BATCH;

/**
 * 发货通知与拣货：通知数量不超过订单未出库数量（扣除其他未完成通知）；新建时按先到期先出生成拣货建议，
 * 仓库确认实际拣货（库位、批次、序列号）后生成销售出库单；设置了「出货需检验」的物料拣货后生成检验任务，合格才能出库
 */
@Service
@RequiredArgsConstructor
public class ScmDeliveryService {

    private static final DataPermissionRule RULE = new DataPermissionRule("scm_delivery", "dept_id", "create_by");

    private final ScmDeliveryMapper deliveryMapper;
    private final ScmDeliveryItemMapper itemMapper;
    private final ScmDeliveryPickMapper pickMapper;
    private final ScmOrderItemMapper orderItemMapper;
    private final ScmOrderService orderService;
    private final ScmTradeDocService tradeDocService;
    private final WmsStockQueryService stockQueryService;
    private final WmsWarehouseService warehouseService;
    private final DocNoService docNoService;
    private final ObjectProvider<ShipmentInspection> inspections;

    @DataPermission(table = "scm_delivery", deptColumn = "dept_id", userColumn = "create_by")
    public PageResult<ScmDelivery> page(long current, long size, String keyword, DeliveryStatus status, Long warehouseId, Long orderId) {
        Page<ScmDelivery> page = Page.of(current, size);
        deliveryMapper.selectPageList(page, keyword, status, warehouseId, orderId);
        return PageResult.of(page);
    }

    public ScmDelivery detail(Long id) {
        getAccessible(id);
        ScmDelivery d = deliveryMapper.selectDetail(id);
        d.setItems(deliveryMapper.selectItems(id));
        d.setPicks(deliveryMapper.selectPicks(id));
        inspections.ifAvailable(i -> d.setInspections(i.results(d.getDeliveryNo())));
        return d;
    }

    @Transactional
    public Long create(DeliveryRequest req) {
        ScmOrder order = orderService.getAccessible(OrderKind.SALES, req.orderId());
        ScmOrderService.checkNotDirect(order);
        if (!order.getStatus().isExecutable()) {
            throw new BizException("scm.error.orderNotApprovedPartiallyDeliveredCannot", order.getOrderNo());
        }
        warehouseService.get(req.warehouseId());
        Map<Long, ScmOrderItem> orderItems = orderItemMapper.selectByOrderId(order.getId()).stream()
                .collect(Collectors.toMap(ScmOrderItem::getId, Function.identity()));
        Map<Long, BigDecimal> noticed = new HashMap<>();
        deliveryMapper.selectNoticedQty(order.getId()).forEach(r -> noticed.put(((Number) r.get("orderItemId")).longValue(),
                new BigDecimal(r.get("qty").toString())));

        LoginUser user = SecurityUtils.getLoginUser();
        ScmDelivery d = new ScmDelivery();
        d.setDeliveryNo(docNoService.next(ScmDocNos.DELIVERY));
        d.setOrderId(order.getId());
        d.setCustomerId(order.getPartnerId());
        d.setWarehouseId(req.warehouseId());
        d.setShipDate(req.shipDate() == null ? LocalDate.now() : req.shipDate());
        d.setStatus(DeliveryStatus.PENDING);
        d.setRemark(req.remark());
        d.setDeptId(user.deptId());
        deliveryMapper.insert(d);

        for (DeliveryRequest.Item r : req.items()) {
            ScmOrderItem oi = orderItems.get(r.orderItemId());
            if (oi == null) {
                throw new BizException("scm.error.orderLineDoesNotBelongOrder", order.getOrderNo());
            }
            if (oi.isVirtualGoods()) {
                // 服务项目不需要仓库拣货发货，直接在销售出库中录入
                throw new BizException("scm.error.virtualLineNoDelivery", oi.getMaterialCode(), oi.getMaterialName());
            }
            BigDecimal max = oi.remainingQty().subtract(noticed.getOrDefault(oi.getId(), BigDecimal.ZERO));
            if (r.qty().compareTo(max) > 0) {
                throw new BizException("scm.error.noticeQuantityExceedsUndeliveredUnNoticed", oi.getMaterialCode(), oi.getMaterialName(),
                        max.max(BigDecimal.ZERO).stripTrailingZeros().toPlainString());
            }
            noticed.merge(oi.getId(), r.qty(), BigDecimal::add);
            ScmDeliveryItem item = new ScmDeliveryItem();
            item.setDeliveryId(d.getId());
            item.setOrderItemId(oi.getId());
            item.setMaterialId(oi.getMaterialId());
            item.setQty(r.qty());
            item.setRemark(r.remark());
            itemMapper.insert(item);
        }
        suggest(d.getId(), req.warehouseId());
        return d.getId();
    }

    /** 重新生成拣货建议（库存变化后） */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void resuggest(Long id) {
        deliveryMapper.lockById(id);
        ScmDelivery d = getStatus(id, DeliveryStatus.PENDING);
        suggest(id, d.getWarehouseId());
    }

    /** 确认拣货：按实际拣货的库位、批次、序列号保存，每个通知明细的拣货合计须等于通知数量 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void confirmPick(Long id, PickRequest req) {
        deliveryMapper.lockById(id);
        ScmDelivery d = getStatus(id, DeliveryStatus.PENDING, DeliveryStatus.PICKED);
        Map<Long, ScmDeliveryItem> items = deliveryMapper.selectItems(id)
                .stream().collect(Collectors.toMap(ScmDeliveryItem::getId, Function.identity()));
        Map<Long, BigDecimal> picked = new HashMap<>();
        List<ScmDeliveryPick> picks = new ArrayList<>();
        for (PickRequest.Line l : req.picks()) {
            ScmDeliveryItem item = items.get(l.deliveryItemId());
            if (item == null) {
                throw new BizException("scm.error.pickingLineDoesNotBelongDelivery");
            }
            picked.merge(item.getId(), l.qty(), BigDecimal::add);
            String batch = pickBatch(d, item, l.locationId(), l.batchNo());
            picks.add(pick(id, item, l.locationId(), batch, l.qty(), l.serialNos()));
        }
        for (ScmDeliveryItem item : items.values()) {
            if (picked.getOrDefault(item.getId(), BigDecimal.ZERO).compareTo(item.getQty()) != 0) {
                throw new BizException("scm.error.pickedQuantityDoesNotMatchNotice", item.getMaterialCode(), item.getMaterialName(),
                        plain(picked.getOrDefault(item.getId(), BigDecimal.ZERO)), plain(item.getQty()));
            }
        }
        pickMapper.delete(Wrappers.<ScmDeliveryPick>lambdaQuery().eq(ScmDeliveryPick::getDeliveryId, id));
        picks.forEach(pickMapper::insert);
        StatusTransitions.tryChange(deliveryMapper, ScmDelivery::getId, id, ScmDelivery::getStatus, d.getStatus(), DeliveryStatus.PICKED,
                w -> w.set(ScmDelivery::getPickBy, SecurityUtils.getUserIdOrNull()).set(ScmDelivery::getPickTime, LocalDateTime.now()));
        inspections.ifAvailable(i -> i.onPicked(d.getDeliveryNo(), lots(picks)));
    }

    /**
     * 出库：按拣货明细生成销售出库单
     *
     * @return 销售出库单 ID
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Long ship(Long id, LocalDate bizDate, DeliveryShipRequest req) {
        deliveryMapper.lockById(id);
        ScmDelivery d = getStatus(id, DeliveryStatus.PICKED);
        Map<Long, ScmDeliveryItem> items = deliveryMapper.selectItems(id)
                .stream().collect(Collectors.toMap(ScmDeliveryItem::getId, Function.identity()));
        List<ScmDeliveryPick> picks = pickMapper.selectList(Wrappers.<ScmDeliveryPick>lambdaQuery().eq(ScmDeliveryPick::getDeliveryId, id)
                .orderByAsc(ScmDeliveryPick::getId));
        // 升级前的异常拣货不能按旧批号沿用放行结果，也不能在此处改批后直接出库。
        for (ScmDeliveryPick pick : picks) {
            ScmDeliveryItem item = items.get(pick.getDeliveryItemId());
            if (item == null || !item.getMaterialId().equals(pick.getMaterialId())
                    || !pickBatch(d, item, pick.getLocationId(), pick.getBatchNo()).equals(pick.getBatchNo())) {
                throw new BizException("wms.error.pickBatchChanged");
            }
        }
        inspections.ifAvailable(i -> i.checkShip(d.getDeliveryNo(), lots(picks)));
        List<TradeDocItemRequest> lines = picks.stream()
                .map(p -> new TradeDocItemRequest(items.get(p.getDeliveryItemId()).getOrderItemId(), p.getLocationId(), p.getBatchNo(),
                        null, null, p.getQty(), p.getSerialNos(), null))
                .toList();
        Long docId = tradeDocService.createChecked(TradeKind.SALES_OUT, new TradeDocRequest(d.getOrderId(), d.getWarehouseId(),
                bizDate == null ? LocalDate.now() : bizDate, "发货通知 " + d.getDeliveryNo(), null, lines, // i18n-ignore
                null, null, null, req.freight(), req.freightBearer(), req.carrierSupplierId(), null, null,
                req.freightSettle(), req.freightAccountId()));
        if (!StatusTransitions.tryChange(deliveryMapper, ScmDelivery::getId, id, ScmDelivery::getStatus, DeliveryStatus.PICKED,
                DeliveryStatus.SHIPPED, w -> w.set(ScmDelivery::getTradeDocId, docId))) {
            throw new BizException("scm.error.deliveryNoticeStatusHasChangedRefresh");
        }
        return docId;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void cancel(Long id) {
        deliveryMapper.lockById(id);
        ScmDelivery d = getStatus(id, DeliveryStatus.PENDING, DeliveryStatus.PICKED);
        inspections.ifAvailable(i -> i.onCancelled(d.getDeliveryNo()));
        deliveryMapper.update(Wrappers.<ScmDelivery>lambdaUpdate().set(ScmDelivery::getStatus, DeliveryStatus.CANCELLED)
                .eq(ScmDelivery::getId, id).in(ScmDelivery::getStatus, DeliveryStatus.PENDING, DeliveryStatus.PICKED));
    }

    /** 先到期先出：按批次有效期、批次号、库位顺序分配可用库存，库存不足的部分不生成建议 */
    private void suggest(Long id, Long warehouseId) {
        pickMapper.delete(Wrappers.<ScmDeliveryPick>lambdaQuery().eq(ScmDeliveryPick::getDeliveryId, id));
        // 同一物料多行时共用候选库存
        Map<Long, List<Map<String, Object>>> candidates = new HashMap<>();
        for (ScmDeliveryItem item : itemMapper.selectList(Wrappers.<ScmDeliveryItem>lambdaQuery().eq(ScmDeliveryItem::getDeliveryId, id)
                .orderByAsc(ScmDeliveryItem::getId))) {
            List<Map<String, Object>> slots = candidates.computeIfAbsent(item.getMaterialId(),
                    m -> new ArrayList<>(stockQueryService.pickCandidates(warehouseId, m).stream().map(HashMap::new).toList()));
            BigDecimal left = item.getQty();
            for (Map<String, Object> slot : slots) {
                if (left.signum() <= 0) {
                    break;
                }
                BigDecimal avail = new BigDecimal(slot.get("qty").toString());
                if (avail.signum() <= 0) {
                    continue;
                }
                BigDecimal take = avail.min(left);
                slot.put("qty", avail.subtract(take));
                left = left.subtract(take);
                pickMapper.insert(pick(id, item, ((Number) slot.get("locationId")).longValue(), (String) slot.get("batchNo"), take, null));
            }
        }
    }

    /** 非批次物料和销售出库均以空串表示无批次。批次物料把库存行上的批号传递给检验、冻结和出库。 */
    private String pickBatch(ScmDelivery delivery, ScmDeliveryItem item, Long locationId, String batchNo) {
        return Integer.valueOf(1).equals(item.getBatchEnabled())
                ? stockQueryService.pickBatch(delivery.getWarehouseId(), locationId, item.getMaterialId(), batchNo) : NO_BATCH;
    }

    private static List<ShipmentInspection.Lot> lots(List<ScmDeliveryPick> picks) {
        return picks.stream().map(p -> new ShipmentInspection.Lot(p.getMaterialId(), p.getBatchNo(), p.getQty())).toList();
    }

    private static ScmDeliveryPick pick(Long deliveryId, ScmDeliveryItem item, Long locationId, String batchNo, BigDecimal qty, String serials) {
        ScmDeliveryPick p = new ScmDeliveryPick();
        p.setDeliveryId(deliveryId);
        p.setDeliveryItemId(item.getId());
        p.setMaterialId(item.getMaterialId());
        p.setLocationId(locationId == null ? 0L : locationId);
        p.setBatchNo(batchNo == null ? "" : batchNo);
        p.setQty(qty);
        p.setSerialNos(serials == null || serials.isBlank() ? null : serials);
        return p;
    }

    private ScmDelivery getStatus(Long id, DeliveryStatus... statuses) {
        ScmDelivery d = getAccessible(id);
        if (!List.of(statuses).contains(d.getStatus())) {
            throw new BizException("scm.error.deliveryNoticeStatusHasChangedRefresh");
        }
        return d;
    }

    private ScmDelivery getAccessible(Long id) {
        return DataScopes.require(RULE, () -> deliveryMapper.selectById(id), "scm.error.deliveryNoticeDoesNotExistAccess");
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
