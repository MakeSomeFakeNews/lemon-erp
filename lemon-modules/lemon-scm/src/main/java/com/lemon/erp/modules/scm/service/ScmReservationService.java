package com.lemon.erp.modules.scm.service;

import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.modules.scm.dto.ReserveRequest;
import com.lemon.erp.modules.scm.entity.ScmOrder;
import com.lemon.erp.modules.scm.entity.ScmOrderItem;
import com.lemon.erp.modules.scm.event.OrderStatusChangedEvent;
import com.lemon.erp.modules.scm.mapper.ScmOrderItemMapper;
import com.lemon.erp.modules.scm.model.OrderKind;
import com.lemon.erp.modules.scm.model.OrderStatus;
import com.lemon.erp.modules.wms.entity.WmsReservation;
import com.lemon.erp.modules.wms.model.ReservationSource;
import com.lemon.erp.modules.wms.service.StockReservationService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 销售订单预留库存：每行预留不超过未出库数量；销售出库时核销，订单完成、关闭、反审核时释放剩余预留
 */
@Service
@RequiredArgsConstructor
public class ScmReservationService {

    public static final ReservationSource SOURCE_SALES = ReservationSource.SALES;

    private final ScmOrderService orderService;
    private final ScmOrderItemMapper orderItemMapper;
    private final StockReservationService reservationService;

    public List<WmsReservation> list(Long orderId) {
        orderService.getAccessible(OrderKind.SALES, orderId);
        return reservationService.bySource(SOURCE_SALES, orderId);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void reserve(Long orderId, ReserveRequest req) {
        ScmOrder order = lockForReservation(orderId);
        Map<Long, ScmOrderItem> items = orderItemMapper.selectByOrderId(orderId).stream()
                .collect(Collectors.toMap(ScmOrderItem::getId, Function.identity()));
        Map<Long, BigDecimal> reserved = reservedByItem(orderId);
        for (ReserveRequest.Line l : req.lines()) {
            ScmOrderItem item = items.get(l.orderItemId());
            if (item == null) {
                throw new BizException("scm.error.orderLineDoesNotBelongOrder", order.getOrderNo());
            }
            if (item.isVirtualGoods()) {
                throw new BizException("scm.error.virtualLineNoReserve", item.getMaterialCode(), item.getMaterialName());
            }
            BigDecimal max = item.remainingQty().subtract(reserved.getOrDefault(item.getId(), BigDecimal.ZERO));
            if (l.qty().compareTo(max) > 0) {
                throw new BizException("scm.error.reservedQuantityExceedsUndeliveredUnreservedQuantity", item.getMaterialCode(), item.getMaterialName(),
                        max.max(BigDecimal.ZERO).stripTrailingZeros().toPlainString());
            }
            reservationService.reserve(SOURCE_SALES, orderId, item.getId(), order.getOrderNo(), l.warehouseId(), item.getMaterialId(),
                    l.qty(), null);
            reserved.merge(item.getId(), l.qty(), BigDecimal::add);
        }
    }

    /**
     * 一键预留：每行按「未出库 - 已预留」和仓库空闲库存的较小值预留
     *
     * @return 预留的行数
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public int reserveAvailable(Long orderId, Long warehouseId) {
        ScmOrder order = lockForReservation(orderId);
        Long wh = warehouseId != null ? warehouseId : order.getWarehouseId();
        if (wh == null) {
            throw new BizException("scm.error.selectWarehouseReserve");
        }
        List<ScmOrderItem> items = orderItemMapper.selectByOrderId(orderId);
        Map<Long, BigDecimal> reserved = reservedByItem(orderId);
        Map<Long, BigDecimal> free = reservationService.free(wh, items.stream().map(ScmOrderItem::getMaterialId).distinct().toList());
        int count = 0;
        for (ScmOrderItem item : items) {
            if (item.isVirtualGoods()) {
                continue;
            }
            BigDecimal need = item.remainingQty().subtract(reserved.getOrDefault(item.getId(), BigDecimal.ZERO));
            BigDecimal qty = need.min(free.getOrDefault(item.getMaterialId(), BigDecimal.ZERO));
            if (qty.signum() > 0) {
                reservationService.reserve(SOURCE_SALES, orderId, item.getId(), order.getOrderNo(), wh, item.getMaterialId(), qty, "一键预留"); // i18n-ignore
                free.merge(item.getMaterialId(), qty.negate(), BigDecimal::add);
                count++;
            }
        }
        return count;
    }

    @Transactional
    public void release(Long orderId) {
        orderService.getAccessible(OrderKind.SALES, orderId);
        reservationService.release(SOURCE_SALES, orderId);
    }

    /** 销售出库：先核销本订单在出库仓库的预留 */
    void consume(Long orderItemId, Long warehouseId, BigDecimal qty) {
        reservationService.consume(SOURCE_SALES, orderItemId, warehouseId, qty);
    }

    /** 所有出库明细先按发货仓核销，异仓发货导致多占的部分再按本行最新未发数量释放 */
    void trim(Long orderItemId) {
        reservationService.trim(SOURCE_SALES, orderItemId, orderItemMapper.selectById(orderItemId).remainingQty());
    }

    /** 订单出库完成后释放剩余预留（预留在其他仓库、从别的仓库发了货的情况） */
    void releaseIfDone(Long orderId) {
        ScmOrder order = orderService.getAccessible(OrderKind.SALES, orderId);
        if (order.getStatus() == OrderStatus.COMPLETED) {
            reservationService.release(SOURCE_SALES, orderId);
        }
    }

    /** 订单关闭、反审核后释放预留 */
    @EventListener
    public void onOrderStatusChanged(OrderStatusChangedEvent e) {
        if (e.kind() == OrderKind.SALES
                && (e.status() == OrderStatus.CLOSED || e.status() == OrderStatus.DRAFT)) {
            reservationService.release(SOURCE_SALES, e.orderId());
        }
    }

    /** 预读只用于鉴权和确定物料范围，不能带着订单锁等待库存。锁齐后再读取行余额、已预留量和仓库库存 */
    private ScmOrder lockForReservation(Long orderId) {
        ScmOrderService.checkNotDirect(orderService.getAccessible(OrderKind.SALES, orderId));
        Set<Long> materials = orderItemMapper.selectByOrderId(orderId).stream().map(ScmOrderItem::getMaterialId).collect(Collectors.toSet());
        reservationService.lockMaterials(materials);
        orderService.lockForReservation(orderId);
        List<ScmOrderItem> current = orderItemMapper.selectForUpdate(orderId);
        if (current.stream().anyMatch(i -> !materials.contains(i.getMaterialId()))) {
            // 等待期间新增了物料，不能越过已取得的锁补锁。
            throw new BizException("scm.error.orderStatusHasChangedRefresh");
        }
        return orderService.getAccessible(OrderKind.SALES, orderId);
    }

    private Map<Long, BigDecimal> reservedByItem(Long orderId) {
        Map<Long, BigDecimal> map = new HashMap<>();
        reservationService.bySource(SOURCE_SALES, orderId).forEach(r -> map.merge(r.getSourceItemId(), r.getQty(), BigDecimal::add));
        return map;
    }
}
