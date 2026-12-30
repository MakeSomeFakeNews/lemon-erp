package com.lemon.erp.modules.wms.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.i18n.Messages;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.framework.period.BizPeriodGuard;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.framework.security.datascope.DataScopes;
import com.lemon.erp.modules.wms.dto.StockDocItemRequest;
import com.lemon.erp.modules.wms.dto.StockFlowView;
import com.lemon.erp.modules.wms.dto.StockDocRequest;
import com.lemon.erp.modules.wms.dto.TransferReceiveRequest;
import com.lemon.erp.modules.wms.dto.TransferResolveRequest;
import com.lemon.erp.modules.wms.dto.TransferTransitView;
import com.lemon.erp.modules.wms.entity.WmsMaterial;
import com.lemon.erp.modules.wms.entity.WmsStockDoc;
import com.lemon.erp.modules.wms.entity.WmsStockDocItem;
import com.lemon.erp.modules.wms.entity.WmsTransferDiff;
import com.lemon.erp.modules.wms.entity.WmsTransferReceipt;
import com.lemon.erp.modules.wms.entity.WmsTransferReceiptItem;
import com.lemon.erp.modules.wms.mapper.WmsStockDocItemMapper;
import com.lemon.erp.modules.wms.mapper.WmsStockDocMapper;
import com.lemon.erp.modules.wms.mapper.WmsTransferDiffMapper;
import com.lemon.erp.modules.wms.mapper.WmsTransferReceiptItemMapper;
import com.lemon.erp.modules.wms.mapper.WmsTransferReceiptMapper;
import com.lemon.erp.modules.wms.model.DocStatus;
import com.lemon.erp.modules.wms.model.StockBizType;
import com.lemon.erp.modules.wms.model.StockChange;
import com.lemon.erp.modules.wms.model.StockOutType;
import com.lemon.erp.modules.wms.model.TransferDiffType;
import com.lemon.erp.modules.wms.model.TransferResolution;
import lombok.RequiredArgsConstructor;
import org.apache.ibatis.session.SqlSessionFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.lemon.erp.modules.wms.model.StockBizType.TRANSFER;
import static com.lemon.erp.modules.wms.model.WmsConstants.STOCK_DOC_RULE;
import static com.lemon.erp.modules.wms.model.WmsConstants.joinSerials;
import static com.lemon.erp.modules.wms.model.WmsConstants.splitSerials;

/**
 * 在途调拨的分批验收与差异处理（issue #124）。在途调拨确认时调出仓库扣减、数量挂在途（按调拨单明细跟踪），之后：
 * <ul>
 *   <li><b>调拨入库（验收）</b>：调入仓库引用调拨单分批验收，每次一张验收单（物流单号、车牌、备注），验收入库的数量进入调入仓库，
 *       按调出时的批次、序列号入库；同时可登记差异（少到 / 破损 / 错发 / 多发），差异数量不入调入仓库</li>
 *   <li><b>差异处理</b>：退回调出仓（数量回到调出仓库）、确认损耗（退回调出仓库后生成报废出库单，按调出成本计入损失）、
 *       让步接收（入调入仓库）。多发在实发之外：退回为实物退回、不变动库存，让步接收生成一张调出仓 → 调入仓的调拨单草稿</li>
 *   <li><b>处理未到量</b>：确有丢失（确认损耗）或未发出 / 召回（退回调出仓）时，由有权限的人关闭剩余的未到量</li>
 *   <li><b>关单</b>：实发 = 已验收 + 退回 + 损耗，且没有待处理的差异时自动完成；否则为在途 / 部分到货 / 验收异常，不能手工完成</li>
 * </ul>
 * 成本：在途期间仍属本公司存货（实时成本的计价数量不变），验收、退回、损耗都按调出时的成本单价计价；调拨价只是内部结算价。
 * 验收、退回、让步接收的流水按各自的操作日期统计（{@code wms_stock_flow.biz_date}），同一张单据的各次操作串行执行（单据行锁）
 */
@Service
@RequiredArgsConstructor
public class WmsTransferTransitService {

    /** 调拨验收单号的编码规则标识 */
    public static final String RECEIPT_NO = "DR";

    /** MySQL 的 wms_transfer_diff.serial_nos 为 TEXT，按 UTF-8 编码后的字节数限制单行。 */
    private static final int MYSQL_TEXT_BYTES = 65_535;

    private final SqlSessionFactory sqlSessionFactory;
    private final WmsStockDocMapper docMapper;
    private final WmsStockDocItemMapper itemMapper;
    private final WmsTransferReceiptMapper receiptMapper;
    private final WmsTransferReceiptItemMapper receiptItemMapper;
    private final WmsTransferDiffMapper diffMapper;
    private final DocNoService docNoService;
    private final StockService stockService;
    private final StockCostService costService;
    private final BizPeriodGuard periodGuard;
    private final StockDocValidator validator;
    private final WmsReferenceLoader refs;
    private final WmsStockDocService docService;

    /** 一行明细的一次处理：数量和序列号 */
    private record Part(WmsStockDocItem item, BigDecimal qty, List<String> serials) {
    }

    /** 验收单、差异、补发单 */
    public TransferTransitView records(Long id) {
        WmsStockDoc doc = accessible(id);
        Map<Long, List<WmsTransferReceiptItem>> lines = receiptItemMapper.selectByDocId(id).stream()
                .collect(Collectors.groupingBy(WmsTransferReceiptItem::getReceiptId, LinkedHashMap::new, Collectors.toList()));
        List<WmsTransferReceipt> receipts = receiptMapper.selectByDocId(id);
        receipts.forEach(r -> r.setItems(lines.getOrDefault(r.getId(), List.of())));
        List<WmsStockDoc> supplements = docMapper.selectByOrigin(doc.getId());
        Map<Long, List<String>> serials = new LinkedHashMap<>();
        if (doc.transit()) {
            List<WmsStockDocItem> items = itemMapper.selectList(Wrappers.<WmsStockDocItem>lambdaQuery()
                    .eq(WmsStockDocItem::getDocId, id).orderByAsc(WmsStockDocItem::getId));
            transferSerials(id, items).available().forEach((itemId, set) -> {
                if (!set.isEmpty()) {
                    serials.put(itemId, new ArrayList<>(set));
                }
            });
        }
        return new TransferTransitView(receipts, diffMapper.selectByDocId(id), supplements, serials);
    }

    /**
     * 调拨入库（验收）：本次验收入库的数量进入调入仓库（按调出成本计价），登记的差异挂起待处理
     *
     * @return 验收单 ID
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Long receive(Long id, TransferReceiveRequest req) {
        WmsStockDoc doc = lockReceiving(id);
        LocalDate date = bizDate(doc, req.receiveDate(), false);
        validator.checkReceiveWarehouse(doc);
        Map<Long, WmsStockDocItem> items = lockedItems(id);
        Map<Long, WmsMaterial> materials = refs.materials(items.values().stream().map(WmsStockDocItem::getMaterialId).toList(), false);
        TransferSerials serials = transferSerials(id, items.values());
        List<TransferReceiveRequest.Line> lines = req.lines() == null || req.lines().isEmpty()
                ? items.values().stream().filter(i -> i.getRemainingQty().signum() > 0)
                        .map(i -> new TransferReceiveRequest.Line(i.getId(), i.getRemainingQty(), null, null, null, null, null)).toList()
                : req.lines();

        List<Part> accepted = new ArrayList<>();
        List<WmsTransferDiff> diffs = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (TransferReceiveRequest.Line line : lines) {
            WmsStockDocItem item = items.get(line.itemId());
            if (item == null) {
                throw new BizException("wms.error.transferLineNotFound");
            }
            if (!seen.add(item.getId())) {
                throw new BizException("wms.error.transferLineDuplicated", lineName(item, materials));
            }
            try {
                checkLine(item, line, materials.get(item.getMaterialId()), serials, accepted, diffs);
            } catch (BizException e) {
                throw new BizException("wms.error.transferLine", lineName(item, materials), e.getLocalizedMessage());
            }
        }
        checkOverSerials(serials, diffs);
        BigDecimal totalQty = Decimals.sum(accepted, Part::qty);
        BigDecimal diffQty = Decimals.sum(diffs, WmsTransferDiff::getQty);
        if (totalQty.signum() == 0 && diffQty.signum() == 0) {
            throw new BizException("wms.error.enterReceiveQty");
        }

        WmsTransferReceipt receipt = new WmsTransferReceipt();
        receipt.setReceiptNo(docNoService.next(RECEIPT_NO));
        receipt.setDocId(id);
        receipt.setBizDate(date);
        receipt.setTotalQty(totalQty);
        receipt.setDiffQty(diffQty);
        receipt.setLogisticsNo(trim(req.logisticsNo()));
        receipt.setPlateNo(trim(req.plateNo()));
        receipt.setRemark(trim(req.remark()));
        receiptMapper.insert(receipt);
        if (!accepted.isEmpty()) {
            receiptItemMapper.insertBatch(accepted.stream().map(p -> {
                WmsTransferReceiptItem ri = new WmsTransferReceiptItem();
                ri.setReceiptId(receipt.getId());
                ri.setDocId(id);
                ri.setItemId(p.item().getId());
                ri.setMaterialId(p.item().getMaterialId());
                ri.setQty(p.qty());
                ri.setSerialNos(joinSerials(p.serials()));
                return ri;
            }).toList());
        }
        for (WmsTransferDiff d : diffs) {
            d.setReceiptId(receipt.getId());
            diffMapper.insert(d);
        }
        // 明细进度：验收入库、差异待处理（多发不占用未到量）
        Map<Long, BigDecimal> diffByItem = new HashMap<>();
        diffs.stream().filter(d -> !d.getDiffType().isOver()).forEach(d -> diffByItem.merge(d.getItemId(), d.getQty(), BigDecimal::add));
        Map<Long, BigDecimal> acceptedByItem = new HashMap<>();
        accepted.forEach(p -> acceptedByItem.merge(p.item().getId(), p.qty(), BigDecimal::add));
        Set<Long> touched = new HashSet<>(diffByItem.keySet());
        touched.addAll(acceptedByItem.keySet());
        for (Long itemId : touched) {
            addTransitQty(itemId, acceptedByItem.getOrDefault(itemId, BigDecimal.ZERO), diffByItem.getOrDefault(itemId, BigDecimal.ZERO),
                    BigDecimal.ZERO, BigDecimal.ZERO);
        }
        toTarget(doc, accepted, date);
        docMapper.update(Wrappers.<WmsStockDoc>lambdaUpdate()
                .set(WmsStockDoc::getReceiveBy, SecurityUtils.getUserId())
                .set(WmsStockDoc::getReceiveDate, date)
                .set(WmsStockDoc::getReceiveTime, LocalDateTime.now())
                .eq(WmsStockDoc::getId, id));
        refreshStatus(doc);
        return receipt.getId();
    }

    /**
     * 处理差异：退回调出仓 / 确认损耗 / 让步接收。数量少于差异数量时拆分，剩余的继续待处理
     *
     * @return 处理生成的单据（确认损耗的报废出库单、多发让步接收的调拨单草稿），没有时为空
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Long resolve(Long diffId, TransferResolveRequest req) {
        WmsTransferDiff found = diffMapper.selectById(diffId);
        if (found == null) {
            throw new BizException("wms.error.transferDiffNotFound");
        }
        WmsStockDoc doc = lockReceiving(found.getDocId());
        // 加锁后重新读取，防止并发重复处理
        WmsTransferDiff diff = diffMapper.selectById(diffId);
        if (!diff.pending()) {
            throw new BizException("wms.error.transferDiffResolved");
        }
        TransferResolution action = req.action();
        boolean over = diff.getDiffType().isOver();
        if (over && action == TransferResolution.LOSS) {
            throw new BizException("wms.error.overShipmentCannotLoss");
        }
        WmsStockDocItem item = lockedItems(doc.getId()).get(diff.getItemId());
        WmsMaterial material = refs.materials(List.of(item.getMaterialId()), false).get(item.getMaterialId());
        BigDecimal qty = req.qty() == null ? diff.getQty() : req.qty();
        if (qty.compareTo(diff.getQty()) > 0) {
            throw new BizException("wms.error.resolveQtyExceedsDiff", plain(qty), plain(diff.getQty()));
        }
        if (material.isSerialManaged() && qty.stripTrailingZeros().scale() > 0) {
            throw new BizException("wms.error.quantitySerialManagedMaterialsMustInteger");
        }
        List<String> diffSerials = splitSerials(diff.getSerialNos());
        List<String> serials = List.of();
        if (material.isSerialManaged()) {
            Set<String> pool = new LinkedHashSet<>(diffSerials);
            List<String> given = splitSerials(req.serialNos());
            serials = over ? pickOverSerials(given, qty, diff.getQty(), pool) : pickSerials(given, qty, pool);
        }
        LocalDate date = bizDate(doc, req.bizDate(), action == TransferResolution.LOSS && !over);

        // 部分处理：剩余的另存一条待处理
        if (qty.compareTo(diff.getQty()) < 0) {
            WmsTransferDiff rest = new WmsTransferDiff();
            rest.setDocId(diff.getDocId());
            rest.setItemId(diff.getItemId());
            rest.setReceiptId(diff.getReceiptId());
            rest.setMaterialId(diff.getMaterialId());
            rest.setDiffType(diff.getDiffType());
            rest.setQty(diff.getQty().subtract(qty));
            List<String> left = new ArrayList<>(diffSerials);
            left.removeAll(serials);
            rest.setSerialNos(joinSerials(left));
            rest.setRemark(diff.getRemark());
            diffMapper.insert(rest);
        }
        Part part = new Part(item, qty, serials);
        Long refDocId = null;
        BigDecimal backCost = null;
        if (over) {
            // 多发不在本单的实发中：退回为实物退回（不变动库存），让步接收生成调拨单草稿由调出方确认
            if (action == TransferResolution.ACCEPT) {
                refDocId = overTransfer(doc, part, date, req.remark());
            }
        } else {
            switch (action) {
                case RETURN -> {
                    backCost = toSource(doc, List.of(part), date).get(item.getId());
                    addTransitQty(item.getId(), BigDecimal.ZERO, qty.negate(), qty, BigDecimal.ZERO);
                }
                case LOSS -> {
                    Map<Long, BigDecimal> amounts = toSource(doc, List.of(part), date);
                    backCost = amounts.get(item.getId());
                    refDocId = loss(doc, List.of(part), date, req.remark(), amounts);
                    addTransitQty(item.getId(), BigDecimal.ZERO, qty.negate(), BigDecimal.ZERO, qty);
                }
                case ACCEPT -> {
                    validator.checkReceiveWarehouse(doc);
                    toTarget(doc, List.of(part), date);
                    addTransitQty(item.getId(), qty, qty.negate(), BigDecimal.ZERO, BigDecimal.ZERO);
                }
                default -> throw new IllegalArgumentException(action.name());
            }
        }
        int changed = diffMapper.update(Wrappers.<WmsTransferDiff>lambdaUpdate()
                .set(WmsTransferDiff::getQty, qty)
                .set(WmsTransferDiff::getSerialNos, joinSerials(serials))
                .set(WmsTransferDiff::getResolution, action)
                .set(WmsTransferDiff::getResolveDate, date)
                .set(WmsTransferDiff::getResolveBy, SecurityUtils.getUserId())
                .set(WmsTransferDiff::getResolveTime, LocalDateTime.now())
                .set(WmsTransferDiff::getResolveRemark, trim(req.remark()))
                .set(WmsTransferDiff::getRefDocId, refDocId)
                .set(WmsTransferDiff::getBackCost, backCost)
                .set(WmsTransferDiff::getUpdateTime, LocalDateTime.now())
                .eq(WmsTransferDiff::getId, diffId)
                .isNull(WmsTransferDiff::getResolution));
        if (changed != 1) {
            throw new BizException("wms.error.transferDiffResolved");
        }
        refreshStatus(doc);
        return refDocId;
    }

    /**
     * 处理未到量：全部明细剩余的未到数量退回调出仓（未发出 / 召回），或确认损耗（在途丢失，生成报废出库单），
     * 各生成一条已处理的差异记录
     *
     * @return 确认损耗生成的报废出库单，退回时为空
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Long closeRemaining(Long id, TransferResolveRequest req) {
        TransferResolution action = req.action();
        if (action == TransferResolution.ACCEPT) {
            throw new BizException("wms.error.remainingCannotAccept");
        }
        WmsStockDoc doc = lockReceiving(id);
        LocalDate date = bizDate(doc, req.bizDate(), action == TransferResolution.LOSS);
        Map<Long, WmsStockDocItem> items = lockedItems(id);
        Map<Long, Set<String>> available = transferSerials(id, items.values()).available();
        List<Part> parts = new ArrayList<>();
        for (WmsStockDocItem item : items.values()) {
            BigDecimal rest = item.getRemainingQty();
            if (rest.signum() > 0) {
                // 关闭全部未到量，调出时记录的序列号应恰好剩余这么多。普通物料的数量可以有小数或超过 int 范围。
                Set<String> serials = available.getOrDefault(item.getId(), Set.of());
                if (item.getSerialNos() != null && !item.getSerialNos().isBlank() && rest.compareTo(BigDecimal.valueOf(serials.size())) != 0) {
                    throw new BizException("wms.error.numberSerialNumbersDoesNotMatch", serials.size(), plain(rest));
                }
                parts.add(new Part(item, rest, List.copyOf(serials)));
            }
        }
        if (parts.isEmpty()) {
            throw new BizException("wms.error.transferNoRemaining", doc.getDocNo());
        }
        Map<Long, BigDecimal> amounts = toSource(doc, parts, date);
        Long refDocId = action == TransferResolution.LOSS ? loss(doc, parts, date, req.remark(), amounts) : null;
        LocalDateTime now = LocalDateTime.now();
        for (Part p : parts) {
            WmsTransferDiff d = new WmsTransferDiff();
            d.setDocId(id);
            d.setItemId(p.item().getId());
            d.setMaterialId(p.item().getMaterialId());
            d.setDiffType(action == TransferResolution.LOSS ? TransferDiffType.LOST : TransferDiffType.SHORT);
            d.setQty(p.qty());
            d.setSerialNos(joinSerials(p.serials()));
            d.setResolution(action);
            d.setResolveDate(date);
            d.setResolveBy(SecurityUtils.getUserId());
            d.setResolveTime(now);
            d.setResolveRemark(trim(req.remark()));
            d.setRefDocId(refDocId);
            d.setBackCost(amounts.get(p.item().getId()));
            diffMapper.insert(d);
            boolean lost = action == TransferResolution.LOSS;
            addTransitQty(p.item().getId(), BigDecimal.ZERO, BigDecimal.ZERO,
                    lost ? BigDecimal.ZERO : p.qty(), lost ? p.qty() : BigDecimal.ZERO);
        }
        refreshStatus(doc);
        return refDocId;
    }

    // ---------------------------------------------------------------- 校验

    /**
     * 校验一行验收：验收 + 差异（多发除外）不超过未到量，序列号从未到的序列号中选择（不填按顺序取）
     */
    private void checkLine(WmsStockDocItem item, TransferReceiveRequest.Line line, WmsMaterial material, TransferSerials transfer,
                           List<Part> accepted, List<WmsTransferDiff> diffs) {
        BigDecimal qty = line.qty() == null ? BigDecimal.ZERO : line.qty();
        BigDecimal diffQty = line.diffQty() == null ? BigDecimal.ZERO : line.diffQty();
        TransferDiffType type = line.diffType();
        if (diffQty.signum() > 0 && type == null) {
            throw new BizException("wms.error.selectDiffType");
        }
        if (type == TransferDiffType.LOST) {
            throw new BizException("wms.error.lostOnlyForRemaining");
        }
        boolean over = type != null && type.isOver();
        BigDecimal used = qty.add(over ? BigDecimal.ZERO : diffQty);
        BigDecimal remaining = item.getRemainingQty();
        if (used.compareTo(remaining) > 0) {
            throw new BizException("wms.error.receiveExceedsRemaining", plain(used), plain(remaining));
        }
        boolean serial = material.isSerialManaged();
        if (serial && (qty.stripTrailingZeros().scale() > 0 || diffQty.stripTrailingZeros().scale() > 0)) {
            throw new BizException("wms.error.quantitySerialManagedMaterialsMustInteger");
        }
        Set<String> pool = transfer.available().get(item.getId());
        if (qty.signum() > 0) {
            List<String> serials = serial ? pickSerials(splitSerials(line.serialNos()), qty, pool) : List.of();
            serials.forEach(pool::remove);
            accepted.add(new Part(item, qty, serials));
        }
        if (diffQty.signum() > 0) {
            List<String> serials;
            if (!serial) {
                serials = List.of();
            } else if (over) {
                // 多发允许只登记部分序列号。实发、历次多发及本次其他行都不能重复使用同一物料的序列号。
                serials = StockDocRules.checkSerials(line.diffSerialNos(), diffQty, material, false, new HashSet<>());
            } else {
                serials = pickSerials(splitSerials(line.diffSerialNos()), diffQty, pool);
            }
            WmsTransferDiff d = new WmsTransferDiff();
            d.setDocId(item.getDocId());
            d.setItemId(item.getId());
            d.setMaterialId(item.getMaterialId());
            d.setDiffType(type);
            d.setQty(diffQty);
            String serialText = joinSerials(serials);
            if (over && serialText != null && "mysql".equals(sqlSessionFactory.getConfiguration().getDatabaseId())
                    && serialText.getBytes(StandardCharsets.UTF_8).length > MYSQL_TEXT_BYTES) {
                throw new BizException("wms.error.overSerialLineTooLong");
            }
            d.setSerialNos(serialText);
            d.setRemark(trim(line.diffRemark()));
            diffs.add(d);
        }
    }

    /** 每条查重语句最多比较两组序列号，避免大量 UNION ALL 超出解析器栈深。 */
    private static final int SERIAL_CHECK_BATCH = 512;

    /** 同一物料合并校验，既比较本次各行，也按库存唯一键的排序规则比较已登记的多发号和实发号。 */
    private void checkOverSerials(TransferSerials serials, List<WmsTransferDiff> diffs) {
        Map<Long, List<String>> proposed = new LinkedHashMap<>();
        for (WmsTransferDiff diff : diffs) {
            if (diff.getDiffType().isOver() && diff.getSerialNos() != null) {
                proposed.computeIfAbsent(diff.getMaterialId(), k -> new ArrayList<>()).addAll(splitSerials(diff.getSerialNos()));
            }
        }
        proposed.forEach((materialId, incoming) -> {
            List<String> registered = new ArrayList<>(serials.registered().get(materialId));
            for (int i = 0; i < incoming.size(); i += SERIAL_CHECK_BATCH) {
                List<String> part = incoming.subList(i, Math.min(i + SERIAL_CHECK_BATCH, incoming.size()));
                // 即使没有历史号，也要检查当前分组内部的重复。
                int start = 0;
                do {
                    int end = Math.min(start + SERIAL_CHECK_BATCH, registered.size());
                    String duplicate = diffMapper.duplicateOverSerial(registered.subList(start, end), part);
                    if (duplicate != null) {
                        throw new BizException("wms.error.overSerialInDoc", duplicate);
                    }
                    start = end;
                } while (start < registered.size());
                registered.addAll(part);
            }
        });
    }

    /**
     * 从可选的序列号中选出 qty 个：填写了的须个数一致、都在可选范围内且不重复；没填的按顺序取
     */
    private static List<String> pickSerials(List<String> given, BigDecimal qty, Set<String> pool) {
        long count = qty.longValueExact();
        if (given.isEmpty()) {
            if (pool.size() < count) {
                throw new BizException("wms.error.numberSerialNumbersDoesNotMatch", pool.size(), count);
            }
            return pool.stream().limit(count).toList();
        }
        if (given.size() != count) {
            throw new BizException("wms.error.numberSerialNumbersDoesNotMatch", given.size(), count);
        }
        Set<String> unique = new HashSet<>();
        for (String sn : given) {
            if (!pool.contains(sn) || !unique.add(sn)) {
                throw new BizException("wms.error.serialNotInTransit", sn);
            }
        }
        return given;
    }

    /** 只有多发可含未登记序列号的实物。按顺序优先处理已知号，指定时须保证剩余数量容得下未选的已知号。 */
    private static List<String> pickOverSerials(List<String> given, BigDecimal qty, BigDecimal total, Set<String> pool) {
        BigDecimal known = BigDecimal.valueOf(pool.size());
        BigDecimal count = given.isEmpty() ? qty.min(known) : BigDecimal.valueOf(given.size());
        if (count.compareTo(qty) > 0 || known.subtract(count).compareTo(total.subtract(qty)) > 0) {
            throw new BizException("wms.error.numberSerialNumbersDoesNotMatch", plain(count), plain(qty));
        }
        return pickSerials(given, count, pool);
    }

    /** 实发序列号按行跟踪剩余可验收数量；多发查重按物料覆盖整张单据，包含已经处理的差异。 */
    private record TransferSerials(Map<Long, Set<String>> available, Map<Long, Set<String>> registered) {}

    private TransferSerials transferSerials(Long docId, java.util.Collection<WmsStockDocItem> items) {
        Map<Long, Set<String>> used = new HashMap<>();
        Map<Long, Set<String>> registered = new HashMap<>();
        receiptItemMapper.selectList(Wrappers.<WmsTransferReceiptItem>lambdaQuery()
                        .select(WmsTransferReceiptItem::getItemId, WmsTransferReceiptItem::getSerialNos)
                        .eq(WmsTransferReceiptItem::getDocId, docId))
                .forEach(r -> used.computeIfAbsent(r.getItemId(), k -> new HashSet<>()).addAll(splitSerials(r.getSerialNos())));
        diffMapper.selectList(Wrappers.<WmsTransferDiff>lambdaQuery()
                        .select(WmsTransferDiff::getItemId, WmsTransferDiff::getMaterialId, WmsTransferDiff::getDiffType, WmsTransferDiff::getSerialNos)
                        .eq(WmsTransferDiff::getDocId, docId))
                .forEach(d -> {
                    if (d.getDiffType().isOver()) {
                        registered.computeIfAbsent(d.getMaterialId(), k -> new HashSet<>()).addAll(splitSerials(d.getSerialNos()));
                    } else {
                        used.computeIfAbsent(d.getItemId(), k -> new HashSet<>()).addAll(splitSerials(d.getSerialNos()));
                    }
                });
        Map<Long, Set<String>> map = new HashMap<>();
        for (WmsStockDocItem item : items) {
            Set<String> set = new LinkedHashSet<>(splitSerials(item.getSerialNos()));
            registered.computeIfAbsent(item.getMaterialId(), k -> new HashSet<>()).addAll(set);
            set.removeAll(used.getOrDefault(item.getId(), Set.of()));
            map.put(item.getId(), set);
        }
        return new TransferSerials(map, registered);
    }

    /**
     * 操作日期：为空取当天，不能早于调拨日期；退回、验收按调拨（只影响总账）做结账校验，损耗影响存货成本按出库校验
     */
    private LocalDate bizDate(WmsStockDoc doc, LocalDate given, boolean affectsCost) {
        LocalDate date = given == null ? LocalDate.now() : given;
        if (date.isBefore(doc.getBizDate())) {
            throw new BizException("wms.error.receiveDateBeforeTransferDate", date, doc.getBizDate());
        }
        if (affectsCost) {
            periodGuard.checkStockOpen(date, "wms.label.transferLoss");
        } else {
            periodGuard.checkOpen(date, "wms.label.transferReceipt");
        }
        return date;
    }

    // ---------------------------------------------------------------- 库存变动

    /** 入调入仓库：调入库位、调出的批次，按调出成本计价，业务单价为调拨价 */
    private void toTarget(WmsStockDoc doc, List<Part> parts, LocalDate date) {
        move(doc, parts, date, doc.getToWarehouseId(), true);
    }

    /** 退回调出仓库：调出库位、调出的批次，按调出成本计价 */
    private Map<Long, BigDecimal> toSource(WmsStockDoc doc, List<Part> parts, LocalDate date) {
        return move(doc, parts, date, doc.getWarehouseId(), false);
    }

    private Map<Long, BigDecimal> move(WmsStockDoc doc, List<Part> parts, LocalDate date, Long warehouseId, boolean target) {
        if (parts.isEmpty()) {
            return Map.of();
        }
        Map<Long, BigDecimal> costs = costService.transferOutUnits(doc.getId(),
                parts.stream().map(p -> p.item().getMaterialId()).collect(Collectors.toSet()));
        Map<Long, BigDecimal> amounts = partAmounts(doc.getId(), parts);
        stockService.apply(TRANSFER, doc.getId(), doc.getDocNo(), parts.stream()
                .map(p -> StockChange.of(warehouseId, target ? p.item().getToLocationId() : p.item().getLocationId(),
                                p.item().getMaterialId(), p.item().getBatchNo(), p.qty(), p.serials())
                        .withCost(costs.get(p.item().getMaterialId()), p.item().getTransferPrice(), null, null)
                        .withCostAmount(amounts.get(p.item().getId())))
                .toList(), date);
        return amounts;
    }

    /**
     * 各明细本次处理的数量应转出的在途成本：调出金额按累计已处理（验收、退回、损耗）数量分摊，取本次前后之差，
     * 全部处理完时合计正好等于调出金额。须在回写明细进度之前调用，明细为本次处理前的数量
     *
     * @return 明细 ID → 金额，没有计价的不在结果中
     */
    private Map<Long, BigDecimal> partAmounts(Long docId, List<Part> parts) {
        List<StockFlowView> flows = costService.docFlows(TRANSFER, docId);
        List<StockFlowView> out = new ArrayList<>(flows.stream().filter(f -> f.getQty().signum() < 0).toList());
        Map<Long, BigDecimal> dispatched = new HashMap<>();
        for (WmsStockDocItem item : itemMapper.selectList(Wrappers.<WmsStockDocItem>lambdaQuery()
                .eq(WmsStockDocItem::getDocId, docId).orderByAsc(WmsStockDocItem::getId))) {
            out.stream().filter(f -> f.getMaterialId().equals(item.getMaterialId()) && f.getLocationId().equals(item.getLocationId())
                    && f.getBatchNo().equals(item.getBatchNo()) && f.getQty().negate().compareTo(item.getQty()) == 0).findFirst().ifPresent(f -> {
                out.remove(f);
                if (f.getCostAmount() != null) {
                    dispatched.put(item.getId(), f.getCostAmount().negate());
                }
            });
        }
        Map<Long, BigDecimal> result = new HashMap<>();
        for (Part p : parts) {
            WmsStockDocItem item = p.item();
            BigDecimal total = dispatched.get(item.getId());
            if (total != null) {
                BigDecimal before = item.getReceivedQty().add(item.getReturnedQty()).add(item.getLostQty());
                result.put(item.getId(), upTo(total, before.add(p.qty()), item.getQty()).subtract(upTo(total, before, item.getQty())));
            }
        }
        settleLegacyRounding(flows, parts, result);
        return result;
    }

    /**
     * 旧版每次验收、退回都按单价独立舍入，实际冲回的金额可能与按累计数量重算的不同。
     * 老流水没有明细 ID，按原单的物料和批次核对在途余额，最后一笔结清，不能把尾差转给其他批次或冲回负数。
     */
    private static void settleLegacyRounding(List<StockFlowView> flows, List<Part> parts, Map<Long, BigDecimal> amounts) {
        record Batch(Long materialId, String batchNo) {}
        Set<Batch> legacy = flows.stream()
                .filter(f -> f.getQty().signum() > 0 && f.getCostAmount() != null && f.getCostRounding() == null)
                .map(f -> new Batch(f.getMaterialId(), f.getBatchNo())).collect(Collectors.toSet());
        if (legacy.isEmpty()) {
            return;
        }
        Map<Batch, BigDecimal> qty = new HashMap<>();
        Map<Batch, BigDecimal> cost = new HashMap<>();
        for (StockFlowView flow : flows) {
            Batch batch = new Batch(flow.getMaterialId(), flow.getBatchNo());
            if (legacy.contains(batch) && flow.getCostAmount() != null) {
                qty.merge(batch, flow.getQty().negate(), BigDecimal::add);
                cost.merge(batch, flow.getCostAmount().negate(), BigDecimal::add);
            }
        }
        for (Part part : parts) {
            WmsStockDocItem item = part.item();
            Batch batch = new Batch(item.getMaterialId(), item.getBatchNo());
            if (legacy.contains(batch) && amounts.containsKey(item.getId())) {
                BigDecimal remaining = qty.merge(batch, part.qty().negate(), BigDecimal::add);
                BigDecimal balance = cost.get(batch).max(BigDecimal.ZERO);
                BigDecimal amount = remaining.signum() == 0 ? balance : amounts.get(item.getId()).min(balance);
                amounts.put(item.getId(), amount);
                cost.put(batch, balance.subtract(amount));
            }
        }
    }

    private static BigDecimal upTo(BigDecimal total, BigDecimal qty, BigDecimal all) {
        return total.multiply(qty).divide(all, 2, RoundingMode.HALF_UP);
    }

    /**
     * 确认损耗：在途数量退回调出仓库，再生成报废出库单（来源单号为调拨单号）按调出成本出库，计入损失（成本凭证按报废出库处理）
     *
     * @return 报废出库单 ID
     */
    private Long loss(WmsStockDoc doc, List<Part> parts, LocalDate date, String remark, Map<Long, BigDecimal> amounts) {
        Map<Long, BigDecimal> costs = costService.transferOutCosts(doc.getId(),
                parts.stream().map(p -> p.item().getMaterialId()).collect(Collectors.toSet()));
        // 报废出库与退回调出仓的金额一致
        List<StockDocItemRequest> lines = parts.stream().map(p -> new StockDocItemRequest(p.item().getMaterialId(),
                p.item().getLocationId(), null, p.item().getBatchNo(), null, null, p.qty(), joinSerials(p.serials()), null, null,
                costs.get(p.item().getMaterialId()), null)).toList();
        String text = "调拨损耗 " + doc.getDocNo() + (remark == null || remark.isBlank() ? "" : " " + remark.trim()); // i18n-ignore 存入单据备注
        WmsStockDoc out = docService.createConfirmed(StockBizType.OUT, new StockDocRequest(StockOutType.SCRAP, doc.getWarehouseId(), null,
                date, text.length() > 255 ? text.substring(0, 255) : text, lines), doc.getDocNo(), null,
                parts.stream().map(p -> amounts.get(p.item().getId())).toList());
        return out.getId();
    }

    /** 多发让步接收：生成调出仓 → 调入仓的调拨单草稿（直接调拨，关联原单），由调出方确认后调出仓扣减、调入仓入库 */
    private Long overTransfer(WmsStockDoc doc, Part part, LocalDate date, String remark) {
        WmsStockDocItem item = part.item();
        String text = "多发补调 " + doc.getDocNo() + (remark == null || remark.isBlank() ? "" : " " + remark.trim()); // i18n-ignore 存入单据备注
        StockDocRequest req = new StockDocRequest(null, doc.getWarehouseId(), doc.getToWarehouseId(), date,
                text.length() > 255 ? text.substring(0, 255) : text,
                List.of(new StockDocItemRequest(item.getMaterialId(), item.getLocationId(), item.getToLocationId(), item.getBatchNo(),
                        null, null, part.qty(), joinSerials(part.serials()), null)),
                false, null, null, null, null, null, null, null, null, null, null, null, doc.getId());
        return docService.create(TRANSFER, req);
    }

    // ---------------------------------------------------------------- 内部

    /**
     * 按当前进度更新状态：有待处理的差异为验收异常；没有未到量为已完成；已有验收 / 退回 / 损耗为部分到货；否则在途
     */
    private void refreshStatus(WmsStockDoc doc) {
        List<WmsStockDocItem> items = itemMapper.selectList(Wrappers.<WmsStockDocItem>lambdaQuery().eq(WmsStockDocItem::getDocId, doc.getId()));
        boolean pending = diffMapper.exists(Wrappers.<WmsTransferDiff>lambdaQuery()
                .eq(WmsTransferDiff::getDocId, doc.getId()).isNull(WmsTransferDiff::getResolution));
        BigDecimal remaining = Decimals.sum(items, WmsStockDocItem::getRemainingQty);
        boolean progressed = items.stream().anyMatch(i -> i.getReceivedQty().signum() != 0 || i.getReturnedQty().signum() != 0
                || i.getLostQty().signum() != 0);
        DocStatus status = pending ? DocStatus.EXCEPTION
                : remaining.signum() == 0 ? DocStatus.DONE
                : progressed ? DocStatus.PARTIAL : DocStatus.TRANSIT;
        docMapper.update(Wrappers.<WmsStockDoc>lambdaUpdate()
                .set(WmsStockDoc::getStatus, status)
                .set(WmsStockDoc::getUpdateTime, LocalDateTime.now())
                .eq(WmsStockDoc::getId, doc.getId()));
    }

    /** 在数据权限范围内的调拨单 */
    private WmsStockDoc accessible(Long id) {
        return DataScopes.require(STOCK_DOC_RULE, () -> docMapper.selectById(id), doc -> doc.getKind() == TRANSFER,
                "wms.error.doesNotExistAccessDenied", Messages.get(TRANSFER.getLabelKey()));
    }

    /** 数据权限内、未完结的在途调拨单，加行锁 */
    private WmsStockDoc lockReceiving(Long id) {
        accessible(id);
        WmsStockDoc doc = docMapper.selectForUpdate(id);
        if (!doc.transit() || !doc.getStatus().isReceiving()) {
            throw new BizException("wms.error.transferOrderNotTransit", doc.getDocNo());
        }
        return doc;
    }

    private Map<Long, WmsStockDocItem> lockedItems(Long docId) {
        return itemMapper.selectTransitForUpdate(docId).stream()
                .collect(Collectors.toMap(WmsStockDocItem::getId, Function.identity(), (a, b) -> a, LinkedHashMap::new));
    }

    /** 验收、登记差异、处理差异、结清未到量共用同一数量约束，冲突时回滚验收记录和库存变动 */
    private void addTransitQty(Long id, BigDecimal received, BigDecimal diff, BigDecimal returned, BigDecimal lost) {
        if (itemMapper.addTransitQty(id, received, diff, returned, lost) != 1) {
            throw new BizException("wms.error.transitQuantityChanged");
        }
    }

    private static String lineName(WmsStockDocItem item, Map<Long, WmsMaterial> materials) {
        String name = StockService.describe(materials.get(item.getMaterialId()));
        return item.getBatchNo() == null || item.getBatchNo().isEmpty() ? name : name + " " + Messages.get("wms.text.batch", item.getBatchNo());
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
