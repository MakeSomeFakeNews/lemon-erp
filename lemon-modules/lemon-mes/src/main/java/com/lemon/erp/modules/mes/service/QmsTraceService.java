package com.lemon.erp.modules.mes.service;

import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.modules.mes.dto.QmsTraceViews.BatchKey;
import com.lemon.erp.modules.mes.dto.QmsTraceViews.Node;
import com.lemon.erp.modules.mes.dto.QmsTraceViews.Trace;
import com.lemon.erp.modules.mes.mapper.QmsTraceMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 批次追溯：反向查生产该批次用了哪些物料批次、来自哪些供应商，正向查该批次用到了哪些产品批次、卖给了哪些客户。
 * 按工单关联：同一工单领用的全部批次都视为用于该工单的全部产出。没有启用批次管理的物料只列出，不再展开
 */
@Service
@RequiredArgsConstructor
public class QmsTraceService {

    private static final int MAX_NODES = 1000;

    private final QmsTraceMapper traceMapper;

    public Trace trace(Long materialId, String batchNo) {
        Node batch = traceMapper.selectBatch(materialId, batchNo.trim());
        if (batch == null) {
            throw new BizException("mes.error.batchDoesNotExist", batchNo);
        }
        BatchKey root = key(batch);
        boolean[] truncated = {false};
        List<Node> backward = expand(root, traceMapper::selectComponents, truncated);
        List<Node> forward = expand(root, this::products, truncated);

        List<Node> all = Stream.of(List.of(batch), backward, forward).flatMap(Collection::stream).filter(QmsTraceService::tracked).toList();
        Map<BatchKey, BigDecimal> stock = traceMapper.selectStock(keys(all)).stream()
                .collect(Collectors.toMap(QmsTraceService::key, Node::getStockQty));
        all.forEach(n -> n.setStockQty(stock.getOrDefault(key(n), BigDecimal.ZERO)));
        return new Trace(batch, backward, forward, traceMapper.selectPurchases(keys(join(batch, backward))),
                traceMapper.selectSales(keys(join(batch, forward))), traceMapper.selectInspections(root.materialId(), root.batchNo()),
                traceMapper.selectNcrs(root.materialId(), root.batchNo()), truncated[0]);
    }

    /** 逐层展开：每层一次查询，同一批次只展开一次 */
    private List<Node> expand(BatchKey root, Function<Collection<BatchKey>, List<Node>> next, boolean[] truncated) {
        List<Node> result = new ArrayList<>();
        Map<BatchKey, Integer> level = new HashMap<>();
        level.put(root, null);
        // 已出现过的批次 → 节点 ID
        Map<BatchKey, Integer> seen = new HashMap<>(level);
        while (!level.isEmpty()) {
            Map<BatchKey, Integer> following = new LinkedHashMap<>();
            for (Node n : next.apply(level.keySet())) {
                if (result.size() >= MAX_NODES) {
                    truncated[0] = true;
                    return result;
                }
                n.setId(result.size() + 1);
                n.setParentId(level.get(new BatchKey(n.getKeyMaterialId(), n.getKeyBatchNo())));
                result.add(n);
                if (tracked(n)) {
                    if (seen.containsKey(key(n))) {
                        n.setRepeated(true);
                    } else {
                        seen.put(key(n), n.getId());
                        following.put(key(n), n.getId());
                    }
                }
            }
            level = following;
        }
        return result;
    }

    /** 领用了各批次的工单，按完工入库的批次各一行；还没有完工入库的工单一行，批次为空 */
    private List<Node> products(Collection<BatchKey> keys) {
        List<Node> wos = traceMapper.selectUsedBy(keys);
        if (wos.isEmpty()) {
            return wos;
        }
        Map<Long, List<Node>> outputs = traceMapper.selectOutputs(wos.stream().map(Node::getWoId).distinct().toList()).stream()
                .collect(Collectors.groupingBy(Node::getWoId));
        List<Node> result = new ArrayList<>();
        for (Node wo : wos) {
            List<Node> outs = outputs.getOrDefault(wo.getWoId(), List.of());
            if (outs.isEmpty()) {
                result.add(output(wo, "", BigDecimal.ZERO));
            }
            outs.forEach(o -> result.add(output(wo, o.getBatchNo(), o.getQty())));
        }
        return result;
    }

    private static Node output(Node wo, String batchNo, BigDecimal qty) {
        Node n = new Node();
        n.setKeyMaterialId(wo.getKeyMaterialId());
        n.setKeyBatchNo(wo.getKeyBatchNo());
        n.setWoId(wo.getWoId());
        n.setWoNo(wo.getWoNo());
        n.setMaterialId(wo.getMaterialId());
        n.setMaterialCode(wo.getMaterialCode());
        n.setMaterialName(wo.getMaterialName());
        n.setUnit(wo.getUnit());
        n.setBatchNo(batchNo);
        n.setQty(qty);
        return n;
    }

    private static List<Node> join(Node batch, List<Node> nodes) {
        return Stream.concat(Stream.of(batch), nodes.stream().filter(QmsTraceService::tracked)).toList();
    }

    private static List<BatchKey> keys(List<Node> nodes) {
        return nodes.stream().map(QmsTraceService::key).distinct().toList();
    }

    private static BatchKey key(Node n) {
        return new BatchKey(n.getMaterialId(), n.getBatchNo());
    }

    private static boolean tracked(Node n) {
        return StringUtils.hasText(n.getBatchNo());
    }
}
