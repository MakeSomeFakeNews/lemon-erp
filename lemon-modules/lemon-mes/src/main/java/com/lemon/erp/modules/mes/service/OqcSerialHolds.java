package com.lemon.erp.modules.mes.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.modules.mes.entity.MesOqcLot;
import com.lemon.erp.modules.mes.mapper.MesOqcLotMapper;
import com.lemon.erp.modules.mes.service.OqcCoverageService.Key;
import com.lemon.erp.modules.mes.service.OqcLedger.Slot;
import com.lemon.erp.modules.wms.entity.WmsSerial;
import com.lemon.erp.modules.wms.mapper.WmsMaterialMapper;
import com.lemon.erp.modules.wms.mapper.WmsSerialMapper;
import com.lemon.erp.modules.wms.model.SerialStatus;
import com.lemon.erp.modules.wms.model.StockChange;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 序列号在同租户、同物料下唯一。出库与检验共享冻结责任，不共享放行结论。
 * 冻结尚不存在时也须互斥，使用已有物料行作为事务锁。涉及多个物料时按 ID 升序全部锁定，
 * 再读取冻结、变更台账和扣减库存。不能先锁住各自通知的台账再交叉锁定其他通知。
 */
@Component
@RequiredArgsConstructor
class OqcSerialHolds {

    private final WmsMaterialMapper materialMapper;
    private final WmsSerialMapper serialMapper;
    private final MesOqcLotMapper lotMapper;

    void lock(Long materialId) {
        materialMapper.selectForUpdate(materialId);
    }

    /** 确认检验使用 READ COMMITTED。等到物料锁后，出库可能已完成，不能再冻结同库位的其他库存 */
    void checkStock(Long materialId, Set<Slot> target) {
        Map<String, WmsSerial> stock = new HashMap<>();
        serialMapper.selectList(Wrappers.<WmsSerial>lambdaQuery().eq(WmsSerial::getMaterialId, materialId)
                        .in(WmsSerial::getSerialNo, target.stream().map(Slot::serialNo).toList())
                        .eq(WmsSerial::getStatus, SerialStatus.IN_STOCK))
                .forEach(s -> stock.put(s.getSerialNo(), s));
        for (Slot slot : target) {
            WmsSerial s = stock.get(slot.serialNo());
            if (s == null || !slot.warehouseId().equals(s.getWarehouseId()) || !slot.locationId().equals(s.getLocationId())
                    || !slot.key().equals(Key.of(s.getMaterialId(), s.getBatchNo()))) {
                throw new BizException("mes.error.oqcSerialMoved", slot.serialNo());
            }
        }
    }

    /** 确切冻结的实物继续由原单负责。本单的候选组由 OqcLedger 计算差额，不跨单猜测组内归属 */
    void excludeHeld(String deliveryNo, Long materialId, Map<Slot, BigDecimal> rejected) {
        Scope holds = new Scope(lotMapper.selectHolds(materialId, false), deliveryNo);
        for (Slot slot : List.copyOf(rejected.keySet())) {
            if (rejected.get(slot).signum() <= 0) {
                continue;
            }
            if (holds.exact.contains(slot.serialNo())) {
                rejected.remove(slot);
            } else if (holds.uncertain(slot)) {
                throw new BizException("mes.error.oqcSerialUnresolved", slot.serialNo());
            }
        }
    }

    /** 实际扣减前的最后校验。库存业务可能使用可重复读，使用锁定读获取当前的冻结范围 */
    void checkOutbound(List<StockChange> outgoing) {
        Set<Long> ids = new TreeSet<>();
        outgoing.forEach(c -> ids.add(c.materialId()));
        ids.forEach(this::lock);
        Map<Long, Scope> scopes = new HashMap<>();
        for (Long id : ids) {
            scopes.put(id, new Scope(lotMapper.selectHolds(id, true), null));
        }
        for (StockChange c : outgoing) {
            Scope holds = scopes.get(c.materialId());
            Key key = Key.of(c.materialId(), c.batchNo());
            for (String sn : c.serialNos()) {
                if (holds.exact.contains(sn) || holds.uncertain(new Slot(c.warehouseId(), c.locationId(), key, sn))) {
                    throw new BizException("mes.error.oqcSerialFrozen", sn);
                }
            }
        }
    }

    /** 一种物料的有效冻结。仅当历史记录没有任何序列号信息时才按库存位置保护 */
    private static final class Scope {
        private final Set<String> exact = new HashSet<>();
        private final Set<String> candidates = new HashSet<>();
        private final Set<Slot> unknown = new HashSet<>();

        Scope(List<MesOqcLot> rows, String localDelivery) {
            for (MesOqcLot row : rows) {
                if (!row.getSerialNo().isEmpty()) {
                    exact.add(row.getSerialNo());
                } else if (row.getCandidateSerials() == null) {
                    unknown.add(Slot.of(row));
                } else if (!row.getDeliveryNo().equals(localDelivery)) {
                    row.getCandidateSerials().lines().forEach(candidates::add);
                }
            }
        }

        boolean uncertain(Slot slot) {
            return candidates.contains(slot.serialNo()) || unknown.contains(slot.stock());
        }
    }
}
