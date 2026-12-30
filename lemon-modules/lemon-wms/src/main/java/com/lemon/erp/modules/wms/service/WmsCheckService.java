package com.lemon.erp.modules.wms.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.result.PageResult;
import com.lemon.erp.framework.data.DetailLines;
import com.lemon.erp.framework.data.StatusTransitions;
import com.lemon.erp.framework.period.BizPeriodGuard;
import com.lemon.erp.framework.security.LoginUser;
import com.lemon.erp.framework.security.PermissionService;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.framework.security.datascope.DataPermission;
import com.lemon.erp.framework.security.datascope.DataScopes;
import com.lemon.erp.framework.workflow.ApprovalFlow;
import com.lemon.erp.framework.workflow.ApprovalSupport;
import com.lemon.erp.framework.workflow.FlowFinishedEvent;
import com.lemon.erp.modules.wms.dto.CheckItemRequest;
import com.lemon.erp.modules.wms.dto.CheckMaterialItemsRequest;
import com.lemon.erp.modules.wms.dto.CheckMaterialQuery;
import com.lemon.erp.modules.wms.dto.CheckMaterialView;
import com.lemon.erp.modules.wms.dto.CheckRequest;
import com.lemon.erp.modules.wms.dto.DocQuery;
import com.lemon.erp.modules.wms.dto.StockQuery;
import com.lemon.erp.modules.wms.dto.StockView;
import com.lemon.erp.modules.wms.entity.WmsCheck;
import com.lemon.erp.modules.wms.entity.WmsCheckItem;
import com.lemon.erp.modules.wms.entity.WmsLocation;
import com.lemon.erp.modules.wms.entity.WmsMaterial;
import com.lemon.erp.modules.wms.entity.WmsSerial;
import com.lemon.erp.modules.wms.entity.WmsStock;
import com.lemon.erp.modules.wms.entity.WmsWarehouse;
import com.lemon.erp.modules.wms.mapper.WmsCheckItemMapper;
import com.lemon.erp.modules.wms.mapper.WmsCheckMapper;
import com.lemon.erp.modules.wms.mapper.WmsLocationMapper;
import com.lemon.erp.modules.wms.mapper.WmsSerialMapper;
import com.lemon.erp.modules.wms.mapper.WmsStockFlowMapper;
import com.lemon.erp.modules.wms.mapper.WmsStockMapper;
import com.lemon.erp.modules.wms.model.DocStatus;
import com.lemon.erp.modules.wms.model.SerialStatus;
import com.lemon.erp.modules.wms.model.StockBizType;
import com.lemon.erp.modules.wms.model.StockChange;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.lemon.erp.modules.wms.model.WmsConstants.CHECK_RULE;
import static com.lemon.erp.modules.wms.model.WmsConstants.NO_BATCH;
import static com.lemon.erp.modules.wms.model.WmsConstants.NO_LOCATION;
import static com.lemon.erp.modules.wms.model.WmsConstants.batchOrNone;
import static com.lemon.erp.modules.wms.model.WmsConstants.joinSerials;
import static com.lemon.erp.modules.wms.model.WmsConstants.locationOrNone;
import static com.lemon.erp.modules.wms.model.WmsConstants.splitSerials;

/**
 * 盘点单：从物料资料中按条件选择要盘点的物料（盘点仓库的货品、库存条件、一段时间内有过库存变动即动态盘点等），
 * 每次盘点一部分，录入实盘数量后确认，库存调整为实盘数量。
 * <ul>
 *   <li>账面数量以确认时的库存为准（草稿中显示的是最近一次保存时的库存），确认后库存 = 实盘数量</li>
 *   <li>序列号物料按实盘序列号盘点：生成明细时带出在库序列号，确认时多出的序列号盘盈入库、缺少的盘亏出库</li>
 *   <li>实时库存成本：盘盈按明细填写的成本价（为空按确认时的当前均价），盘亏按当前均价</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class WmsCheckService {

    private final WmsCheckMapper checkMapper;
    private final WmsCheckItemMapper itemMapper;
    private final WmsStockMapper stockMapper;
    private final WmsSerialMapper serialMapper;
    private final WmsReferenceLoader refs;
    private final DocNoService docNoService;
    private final StockService stockService;
    private final BizPeriodGuard periodGuard;
    private final ApprovalSupport approvalSupport;
    private final PermissionService permissionService;
    private final StockCostService costService;
    private final WmsStockFlowMapper flowMapper;
    private final WmsLocationMapper locationMapper;

    public static final String PROCESS_KEY = "wms_check";
    private static final ApprovalFlow FLOW = new ApprovalFlow(PROCESS_KEY, "wms_check:");

    @DataPermission(table = "wms_check", deptColumn = "dept_id", userColumn = "create_by")
    public PageResult<WmsCheck> page(long current, long size, DocQuery query) {
        Page<WmsCheck> page = Page.of(current, size);
        checkMapper.selectPageList(page, query);
        return PageResult.of(page);
    }

    public WmsCheck detail(Long id) {
        getAccessible(id);
        WmsCheck check = checkMapper.selectDetail(id);
        List<WmsCheckItem> items = itemMapper.selectByCheckId(id);
        // 当前均价、差异金额（系统计算的成本）只给有「查看成本金额」权限的人；没有该权限的盘点人在确认前能看到、填写盘盈成本价
        boolean costPerm = permissionService.hasPerm(WmsStockDocService.COST_PERM);
        boolean costVisible = costPerm || check.getStatus() != DocStatus.DONE && permissionService.hasAnyPerm("wms:check:add", "wms:check:edit");
        if (!costVisible) {
            items.forEach(i -> i.setCostPrice(null));
        }
        if (costPerm && check.getStatus() == DocStatus.DONE) {
            Map<String, BigDecimal> amounts = new HashMap<>();
            flowMapper.selectSlotCosts(StockBizType.CHECK, id).forEach(r -> amounts.put(slotKey(((Number) r.get("locationId")).longValue(),
                    ((Number) r.get("materialId")).longValue(), (String) r.get("batchNo")), new BigDecimal(r.get("amount").toString())));
            items.forEach(i -> i.setDiffAmount(amounts.get(slotKey(i.getLocationId(), i.getMaterialId(), i.getBatchNo()))));
        } else if (costPerm) {
            fillAvgCost(items);
        }
        check.setCostVisible(costVisible);
        check.setItems(items);
        return check;
    }

    private void fillAvgCost(List<WmsCheckItem> items) {
        Map<Long, BigDecimal> costs = costService.unitCosts(items.stream().map(WmsCheckItem::getMaterialId).collect(Collectors.toSet()));
        items.forEach(i -> i.setAvgCost(costs.get(i.getMaterialId())));
    }

    /**
     * 按当前库存生成盘点明细（不保存），序列号物料带出在库序列号。
     * 电脑端盘点单已不再一次生成整仓明细（issue #123），改为在「选择商品」中按条件勾选；保留供接口调用
     *
     * @param locationId 只盘点该库位，可为空
     * @param keyword    物料编码或名称，可为空
     */
    public List<WmsCheckItem> snapshot(Long warehouseId, Long locationId, String keyword, String category) {
        refs.warehouse(warehouseId, "wms.label.countWarehouse");
        List<StockView> stocks = stockMapper.selectStockList(
                new StockQuery(warehouseId, locationId, null, keyword, null, category, false, null, null));
        Set<Long> serialMaterialIds = stocks.stream().filter(s -> Integer.valueOf(1).equals(s.getSerialEnabled()))
                .map(StockView::getMaterialId).collect(Collectors.toSet());
        Map<String, Set<String>> serials = inStockSerials(warehouseId, serialMaterialIds);
        List<WmsCheckItem> items = stocks.stream().map(s -> {
            WmsCheckItem item = new WmsCheckItem();
            item.setMaterialId(s.getMaterialId());
            item.setMaterialCode(s.getMaterialCode());
            item.setMaterialName(s.getMaterialName());
            item.setSpec(s.getSpec());
            item.setUnit(s.getUnit());
            item.setBatchEnabled(s.getBatchEnabled());
            item.setSerialEnabled(s.getSerialEnabled());
            fillSlot(item, s, serials);
            return item;
        }).toList();
        return withAvgCost(items);
    }

    /**
     * 选择盘点的物料（动态盘点）：数据来源是物料资料，可只列出一段时间内在盘点仓库有过库存变动的物料，
     * 每行带出盘点仓库的当前库存（没有库存为 0）、最近变动时间和最新进货 / 销售日期
     */
    public PageResult<CheckMaterialView> pageMaterials(long current, long size, CheckMaterialQuery query) {
        Page<CheckMaterialView> page = Page.of(current, size);
        checkMapper.selectMaterialPage(page, query);
        List<CheckMaterialView> rows = page.getRecords();
        if (!rows.isEmpty()) {
            Map<Long, CheckMaterialView> stats = checkMapper.selectMaterialStats(query.warehouseId(),
                            rows.stream().map(CheckMaterialView::getId).toList())
                    .stream().collect(Collectors.toMap(CheckMaterialView::getId, Function.identity()));
            rows.forEach(r -> {
                CheckMaterialView s = stats.get(r.getId());
                r.setQty(s == null || s.getQty() == null ? BigDecimal.ZERO : s.getQty());
                if (s != null) {
                    r.setLastChangeTime(s.getLastChangeTime());
                    r.setLastPurchaseDate(s.getLastPurchaseDate());
                    r.setLastSalesDate(s.getLastSalesDate());
                }
            });
            if (query.warehouseId() != null) {
                fillLocations(query.warehouseId(), rows);
            }
        }
        return PageResult.of(page);
    }

    /** 本页物料的货位：盘点仓库中有库存的库位，没有库存的取物料在该仓库的默认库位 */
    private void fillLocations(Long warehouseId, List<CheckMaterialView> rows) {
        Map<Long, Set<String>> stockLocations = new HashMap<>();
        checkMapper.selectMaterialSlots(warehouseId, rows.stream().map(CheckMaterialView::getId).toList()).stream()
                .filter(s -> s.getLocationCode() != null)
                .forEach(s -> stockLocations.computeIfAbsent(s.getMaterialId(), k -> new LinkedHashSet<>()).add(s.getLocationCode()));
        List<Long> defaultIds = rows.stream().filter(r -> !stockLocations.containsKey(r.getId()) && r.getDefaultLocationId() != null)
                .map(CheckMaterialView::getDefaultLocationId).distinct().toList();
        Map<Long, String> defaults = defaultIds.isEmpty() ? Map.of() : locationMapper.selectByIds(defaultIds).stream()
                .filter(l -> Objects.equals(l.getWarehouseId(), warehouseId))
                .collect(Collectors.toMap(WmsLocation::getId, WmsLocation::getCode));
        rows.forEach(r -> {
            Set<String> codes = stockLocations.get(r.getId());
            r.setLocations(codes != null ? String.join(", ", codes)
                    : r.getDefaultLocationId() == null ? null : defaults.get(r.getDefaultLocationId()));
        });
    }

    /**
     * 把选择的物料转为盘点明细（不保存）：有库存的按库存位置各一行（带出账面数量、在库序列号），
     * 盘点仓库没有库存的一行（账面 0，库位取物料在该仓库的默认库位），用于盘点账面为 0 而实物还有的情况
     */
    public List<WmsCheckItem> materialItems(CheckMaterialItemsRequest req) {
        WmsWarehouse warehouse = refs.warehouse(req.warehouseId(), "wms.label.countWarehouse");
        Map<Long, WmsMaterial> materials = refs.materials(req.materialIds(), false);
        Map<Long, List<StockView>> slots = checkMapper.selectMaterialSlots(warehouse.getId(), materials.keySet()).stream()
                .collect(Collectors.groupingBy(StockView::getMaterialId));
        Set<Long> serialMaterialIds = materials.values().stream()
                .filter(m -> m.isSerialManaged() && slots.containsKey(m.getId())).map(WmsMaterial::getId).collect(Collectors.toSet());
        Map<String, Set<String>> serials = inStockSerials(warehouse.getId(), serialMaterialIds);
        // 没有库存的物料：默认库位在盘点仓库时带出
        List<Long> defaultLocationIds = materials.values().stream()
                .filter(m -> !slots.containsKey(m.getId()) && m.getDefaultLocationId() != null)
                .map(WmsMaterial::getDefaultLocationId).distinct().toList();
        Map<Long, WmsLocation> defaultLocations = defaultLocationIds.isEmpty() ? Map.of()
                : locationMapper.selectByIds(defaultLocationIds).stream().collect(Collectors.toMap(WmsLocation::getId, Function.identity()));
        List<WmsCheckItem> items = new ArrayList<>();
        materials.values().stream().filter(m -> !m.isTemplateMaterial())
                .sorted(Comparator.comparing(WmsMaterial::getCode))
                .forEach(m -> {
                    List<StockView> materialSlots = slots.get(m.getId());
                    if (materialSlots != null) {
                        materialSlots.forEach(s -> {
                            WmsCheckItem item = itemOf(m);
                            fillSlot(item, s, serials);
                            items.add(item);
                        });
                        return;
                    }
                    WmsCheckItem item = itemOf(m);
                    WmsLocation location = m.getDefaultLocationId() == null ? null : defaultLocations.get(m.getDefaultLocationId());
                    boolean inWarehouse = location != null && Objects.equals(location.getWarehouseId(), warehouse.getId());
                    item.setLocationId(inWarehouse ? location.getId() : NO_LOCATION);
                    item.setLocationCode(inWarehouse ? location.getCode() : null);
                    item.setBatchNo(NO_BATCH);
                    item.setBookQty(BigDecimal.ZERO);
                    items.add(item);
                });
        return withAvgCost(items);
    }

    private static WmsCheckItem itemOf(WmsMaterial m) {
        WmsCheckItem item = new WmsCheckItem();
        item.setMaterialId(m.getId());
        item.setMaterialCode(m.getCode());
        item.setMaterialName(m.getName());
        item.setSpec(m.getSpec());
        item.setUnit(m.getUnit());
        item.setBatchEnabled(m.getBatchEnabled());
        item.setSerialEnabled(m.getSerialEnabled());
        return item;
    }

    /** 库存位置、账面数量和在库序列号 */
    private static void fillSlot(WmsCheckItem item, StockView s, Map<String, Set<String>> serials) {
        item.setLocationId(s.getLocationId());
        item.setLocationCode(s.getLocationCode());
        item.setBatchNo(s.getBatchNo());
        item.setBookQty(s.getQty());
        Set<String> slotSerials = serials.get(slotKey(s.getLocationId(), s.getMaterialId(), s.getBatchNo()));
        item.setSerialNos(slotSerials == null ? null : joinSerials(List.copyOf(slotSerials)));
    }

    /** 当前均价只给有「查看成本金额」权限的人 */
    private List<WmsCheckItem> withAvgCost(List<WmsCheckItem> items) {
        if (!items.isEmpty() && permissionService.hasPerm(WmsStockDocService.COST_PERM)) {
            fillAvgCost(items);
        }
        return items;
    }

    @Transactional
    public Long create(CheckRequest req) {
        List<WmsCheckItem> items = toItems(req.items());
        validate(req.warehouseId(), items, false);
        fillBookQty(req.warehouseId(), items);
        LoginUser user = SecurityUtils.getLoginUser();
        WmsCheck check = new WmsCheck();
        check.setDocNo(docNoService.next(StockBizType.CHECK));
        check.setWarehouseId(req.warehouseId());
        check.setBizDate(req.bizDate());
        check.setRemark(req.remark());
        check.setFreeze(Boolean.TRUE.equals(req.freeze()) ? 1 : 0);
        check.setStatus(DocStatus.DRAFT);
        check.setDeptId(user.deptId());
        checkMapper.insert(check);
        saveItems(check.getId(), items);
        return check.getId();
    }

    @Transactional
    public void update(Long id, CheckRequest req) {
        getDraft(id);
        List<WmsCheckItem> items = toItems(req.items());
        validate(req.warehouseId(), items, false);
        fillBookQty(req.warehouseId(), items);
        checkMapper.update(Wrappers.<WmsCheck>lambdaUpdate()
                .set(WmsCheck::getWarehouseId, req.warehouseId())
                .set(WmsCheck::getBizDate, req.bizDate())
                .set(WmsCheck::getRemark, req.remark())
                .set(WmsCheck::getFreeze, Boolean.TRUE.equals(req.freeze()) ? 1 : 0)
                .set(WmsCheck::getUpdateTime, LocalDateTime.now())
                .eq(WmsCheck::getId, id)
                .eq(WmsCheck::getStatus, DocStatus.DRAFT));
        DetailLines.replace(itemMapper, WmsCheckItem::getCheckId, id, items, WmsCheckItem::setCheckId, itemMapper::insertBatch);
    }

    @Transactional
    public void delete(List<Long> ids) {
        ids.forEach(this::getDraft);
        itemMapper.delete(Wrappers.<WmsCheckItem>lambdaQuery().in(WmsCheckItem::getCheckId, ids));
        checkMapper.deleteByIds(ids);
    }

    /**
     * 确认盘点：发布了「盘点差异审批」流程且有差异时先审批，审批通过后调整库存；否则直接调整
     *
     * @return true 已发起审批
     */
    @Transactional
    public boolean confirm(Long id) {
        WmsCheck check = getDraft(id);
        periodGuard.checkStockOpen(check.getBizDate(), StockBizType.CHECK.getLabelKey());
        // 只有存在差异时才审批
        if (approvalSupport.isAvailable(FLOW)) {
            List<WmsCheckItem> items = itemMapper.selectList(Wrappers.<WmsCheckItem>lambdaQuery().eq(WmsCheckItem::getCheckId, id));
            validate(check.getWarehouseId(), items, true);
            fillBookQty(check.getWarehouseId(), items);
            BigDecimal gain = BigDecimal.ZERO;
            BigDecimal loss = BigDecimal.ZERO;
            int diffLines = 0;
            for (WmsCheckItem i : items) {
                BigDecimal diff = i.getActualQty().subtract(i.getBookQty());
                if (diff.signum() != 0) {
                    diffLines++;
                }
                gain = diff.signum() > 0 ? gain.add(diff) : gain;
                loss = diff.signum() < 0 ? loss.subtract(diff) : loss;
            }
            if (diffLines > 0) {
                approvalSupport.start(FLOW, id,
                        Map.of("docNo", check.getDocNo(), "gainQty", gain, "lossQty", loss, "diffLines", diffLines),
                        () -> StatusTransitions.change(checkMapper, WmsCheck::getId, id, WmsCheck::getStatus,
                                DocStatus.DRAFT, DocStatus.APPROVING, "wms.error.stockCountHasConfirmedRefresh"),
                        instanceId -> checkMapper.update(Wrappers.<WmsCheck>lambdaUpdate()
                                .set(WmsCheck::getFlowInstanceId, instanceId).eq(WmsCheck::getId, id)));
                return true;
            }
        }
        adjust(check, DocStatus.DRAFT);
        return false;
    }

    @EventListener
    public void onFlowFinished(FlowFinishedEvent e) {
        FLOW.onFinished(e, (id, approved) -> {
            WmsCheck check = checkMapper.selectById(id);
            if (check == null || check.getStatus() != DocStatus.APPROVING) {
                return;
            }
            if (approved) {
                // 送审后可能已核算成本，实际盘盈盘亏过账时再次检查。
                periodGuard.checkStockOpen(check.getBizDate(), StockBizType.CHECK.getLabelKey());
                adjust(check, DocStatus.APPROVING);
            } else {
                StatusTransitions.tryChange(checkMapper, WmsCheck::getId, id, WmsCheck::getStatus,
                        DocStatus.APPROVING, DocStatus.DRAFT);
            }
        });
    }

    /** 按确认时的账面数量计算差异，盘盈入库、盘亏出库，库存调整为实盘数量 */
    private void adjust(WmsCheck check, DocStatus from) {
        Long id = check.getId();
        StatusTransitions.change(checkMapper, WmsCheck::getId, id, WmsCheck::getStatus, from, DocStatus.DONE, w -> w
                        .set(WmsCheck::getConfirmBy, SecurityUtils.getUserId())
                        .set(WmsCheck::getConfirmTime, LocalDateTime.now())
                        .set(WmsCheck::getUpdateTime, LocalDateTime.now()),
                "wms.error.stockCountHasConfirmedRefresh");
        Long warehouseId = check.getWarehouseId();
        List<WmsCheckItem> items = itemMapper.selectList(Wrappers.<WmsCheckItem>lambdaQuery()
                .eq(WmsCheckItem::getCheckId, id).orderByAsc(WmsCheckItem::getId));
        Map<Long, WmsMaterial> materials = validate(warehouseId, items, true);
        fillBookQty(warehouseId, items);

        Set<Long> serialMaterialIds = materials.values().stream().filter(WmsMaterial::isSerialManaged)
                .map(WmsMaterial::getId).collect(Collectors.toSet());
        Map<String, Set<String>> inStock = inStockSerials(warehouseId, serialMaterialIds);
        List<StockChange> changes = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            WmsCheckItem item = items.get(i);
            WmsMaterial material = materials.get(item.getMaterialId());
            BigDecimal diff = item.getActualQty().subtract(item.getBookQty());
            if (!material.isSerialManaged()) {
                changes.add(StockChange.of(warehouseId, item.getLocationId(), item.getMaterialId(), item.getBatchNo(), diff, List.of())
                        .withCost(diff.signum() > 0 ? item.getCostPrice() : null, null, null, null));
                continue;
            }
            Set<String> counted = new LinkedHashSet<>(splitSerials(item.getSerialNos()));
            Set<String> book = inStock.getOrDefault(slotKey(item.getLocationId(), item.getMaterialId(), item.getBatchNo()), Set.of());
            List<String> gain = counted.stream().filter(sn -> !book.contains(sn)).toList();
            List<String> loss = book.stream().filter(sn -> !counted.contains(sn)).toList();
            if (diff.compareTo(BigDecimal.valueOf(gain.size() - loss.size())) != 0) {
                throw new BizException("wms.error.lineBookQuantityDoesNotMatch", i + 1, StockService.describe(material),
                        item.getBookQty().stripTrailingZeros().toPlainString(), book.size());
            }
            if (!loss.isEmpty()) {
                changes.add(StockChange.of(warehouseId, item.getLocationId(), item.getMaterialId(), item.getBatchNo(),
                        BigDecimal.valueOf(-loss.size()), loss));
            }
            if (!gain.isEmpty()) {
                changes.add(StockChange.of(warehouseId, item.getLocationId(), item.getMaterialId(), item.getBatchNo(),
                        BigDecimal.valueOf(gain.size()), gain).withCost(item.getCostPrice(), null, null, null));
            }
        }
        // 保存确认时的账面数量
        DetailLines.replace(itemMapper, WmsCheckItem::getCheckId, id, items, WmsCheckItem::setCheckId, itemMapper::insertBatch);
        stockService.apply(StockBizType.CHECK, id, check.getDocNo(), changes);
    }

    // ---------------------------------------------------------------- 校验

    private WmsCheck getAccessible(Long id) {
        return DataScopes.require(CHECK_RULE, () -> checkMapper.selectById(id), "wms.error.stockCountDoesNotExistAccess");
    }

    private WmsCheck getDraft(Long id) {
        WmsCheck check = getAccessible(id);
        if (check.getStatus() != DocStatus.DRAFT) {
            throw new BizException("wms.error.stockCountHasConfirmedCannotModified", check.getDocNo());
        }
        return check;
    }

    private static List<WmsCheckItem> toItems(List<CheckItemRequest> requests) {
        return requests.stream().map(r -> {
            WmsCheckItem item = new WmsCheckItem();
            item.setMaterialId(r.materialId());
            item.setLocationId(locationOrNone(r.locationId()));
            item.setBatchNo(batchOrNone(r.batchNo()));
            item.setActualQty(r.actualQty());
            item.setSerialNos(joinSerials(splitSerials(r.serialNos())));
            item.setRemark(r.remark());
            item.setCostPrice(r.costPrice());
            return item;
        }).toList();
    }

    /**
     * 校验明细并规范批次、序列号；同一库存位置（库位 + 物料 + 批次）只能出现一次
     *
     * @param strict 确认时为 true：必须填写全部实盘数量
     */
    private Map<Long, WmsMaterial> validate(Long warehouseId, List<WmsCheckItem> items, boolean strict) {
        if (items.isEmpty()) {
            throw new BizException("wms.valid.addCountItems");
        }
        WmsWarehouse warehouse = refs.warehouse(warehouseId, "wms.label.countWarehouse");
        // 盘点允许停用的物料、库位：它们可能还有库存
        Map<Long, WmsMaterial> materials = refs.materials(items.stream().map(WmsCheckItem::getMaterialId).toList(), false);
        Map<Long, WmsLocation> locations = refs.locations(items.stream().map(WmsCheckItem::getLocationId).toList());
        Set<String> slots = new HashSet<>();
        Map<Long, Set<String>> serialsByMaterial = new HashMap<>();
        for (int i = 0; i < items.size(); i++) {
            WmsCheckItem item = items.get(i);
            WmsMaterial material = materials.get(item.getMaterialId());
            try {
                WmsReferenceLoader.checkLocation(locations, item.getLocationId(), warehouse, false);
                if (!material.isBatchManaged()) {
                    item.setBatchNo(NO_BATCH);
                } else if (item.getBatchNo().isEmpty()) {
                    throw new BizException("wms.error.materialBatchManagedEnterBatchNo");
                }
                if (!slots.add(slotKey(item.getLocationId(), item.getMaterialId(), item.getBatchNo()))) {
                    throw new BizException("wms.error.duplicateLinesSameLocationMaterialBatch");
                }
                if (item.getActualQty() == null) {
                    if (strict) {
                        throw new BizException("wms.error.enterCountedQuantity");
                    }
                    item.setSerialNos(null);
                    continue;
                }
                List<String> serials = StockDocRules.checkSerials(item.getSerialNos(), item.getActualQty(), material, true,
                        serialsByMaterial.computeIfAbsent(material.getId(), k -> new HashSet<>()));
                item.setSerialNos(joinSerials(serials));
            } catch (BizException e) {
                throw new BizException("wms.error.line", i + 1, StockService.describe(material), e.getLocalizedMessage());
            }
        }
        return materials;
    }

    /** 账面数量取当前库存 */
    private void fillBookQty(Long warehouseId, List<WmsCheckItem> items) {
        Map<String, BigDecimal> stock = stockMapper.selectList(Wrappers.<WmsStock>lambdaQuery()
                        .eq(WmsStock::getWarehouseId, warehouseId)
                        .in(WmsStock::getMaterialId, items.stream().map(WmsCheckItem::getMaterialId).distinct().toList()))
                .stream().collect(Collectors.toMap(s -> slotKey(s.getLocationId(), s.getMaterialId(), s.getBatchNo()), WmsStock::getQty));
        items.forEach(i -> i.setBookQty(stock.getOrDefault(slotKey(i.getLocationId(), i.getMaterialId(), i.getBatchNo()), BigDecimal.ZERO)));
    }

    /** 仓库中这些物料的在库序列号，按库存位置分组 */
    private Map<String, Set<String>> inStockSerials(Long warehouseId, Collection<Long> materialIds) {
        if (materialIds.isEmpty()) {
            return Map.of();
        }
        return serialMapper.selectList(Wrappers.<WmsSerial>lambdaQuery()
                        .select(WmsSerial::getMaterialId, WmsSerial::getSerialNo, WmsSerial::getLocationId, WmsSerial::getBatchNo)
                        .eq(WmsSerial::getWarehouseId, warehouseId)
                        .eq(WmsSerial::getStatus, SerialStatus.IN_STOCK)
                        .in(WmsSerial::getMaterialId, materialIds)
                        .orderByAsc(WmsSerial::getSerialNo))
                .stream().collect(Collectors.groupingBy(s -> slotKey(s.getLocationId(), s.getMaterialId(), s.getBatchNo()),
                        Collectors.mapping(WmsSerial::getSerialNo, Collectors.toCollection(LinkedHashSet::new))));
    }

    private void saveItems(Long checkId, List<WmsCheckItem> items) {
        items.forEach(i -> i.setCheckId(checkId));
        itemMapper.insertBatch(items);
    }

    private static String slotKey(Long locationId, Long materialId, String batchNo) {
        return locationId + "\n" + materialId + "\n" + batchNo;
    }
}
