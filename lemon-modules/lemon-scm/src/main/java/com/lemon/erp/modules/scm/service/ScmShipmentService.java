package com.lemon.erp.modules.scm.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.result.PageResult;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.framework.data.StatusTransitions;
import com.lemon.erp.framework.security.LoginUser;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.framework.security.datascope.DataPermission;
import com.lemon.erp.framework.security.datascope.DataScopes;
import com.lemon.erp.modules.scm.dto.ShipmentActionRequest;
import com.lemon.erp.modules.scm.dto.ShipmentQuery;
import com.lemon.erp.modules.scm.dto.ShipmentRequest;
import com.lemon.erp.modules.scm.entity.ScmShipment;
import com.lemon.erp.modules.scm.entity.ScmShipmentTrack;
import com.lemon.erp.modules.scm.entity.ScmTradeDoc;
import com.lemon.erp.modules.scm.event.ShipmentShippedEvent;
import com.lemon.erp.modules.scm.mapper.ScmShipmentMapper;
import com.lemon.erp.modules.scm.mapper.ScmShipmentTrackMapper;
import com.lemon.erp.modules.scm.mapper.ScmTradeDocMapper;
import com.lemon.erp.modules.scm.model.FreightBearer;
import com.lemon.erp.modules.scm.model.ShipmentStatus;
import com.lemon.erp.modules.scm.model.TradeKind;
import com.lemon.erp.modules.wms.service.DocNoService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

import static com.lemon.erp.modules.scm.model.ScmConstants.SELF_CARRIER;
import static com.lemon.erp.modules.scm.model.ScmConstants.SHIPMENT_RULE;
import static com.lemon.erp.modules.scm.model.ShipmentStatus.EXCEPTION;
import static com.lemon.erp.modules.scm.model.ShipmentStatus.PENDING;
import static com.lemon.erp.modules.scm.model.ShipmentStatus.SHIPPED;
import static com.lemon.erp.modules.scm.model.ShipmentStatus.SIGNED;

/**
 * 物流发运：由销售出库单生成发运单，记录承运商、运单号、运费，跟踪物流动态直到签收。
 * 状态：待发运 → 运输中 → 已签收；运输中可标记异常，异常处理后重新发货或直接签收。
 * <p>
 * 运费只记一次：销售出库单已登记运费（issue #72）时，发运单带出出库单的运费、承担方和承运商，只读显示，发货时不再生成运费单据
 * （出库单审核时已生成）；出库单没有运费时在发运单上填写，首次发货生成运费单据（与原来一致）
 */
@Service
@RequiredArgsConstructor
public class ScmShipmentService {

    private final ScmShipmentMapper shipmentMapper;
    private final ScmShipmentTrackMapper trackMapper;
    private final ScmTradeDocMapper tradeDocMapper;
    private final DocNoService docNoService;
    private final ScmTradeDocService tradeDocService;
    private final ApplicationEventPublisher eventPublisher;

    @DataPermission(table = "scm_shipment", deptColumn = "dept_id", userColumn = "create_by")
    public PageResult<ScmShipment> page(long current, long size, ShipmentQuery query) {
        Page<ScmShipment> page = Page.of(current, size);
        shipmentMapper.selectPageList(page, query);
        return PageResult.of(page);
    }

    public ScmShipment detail(Long id) {
        getAccessible(id);
        ScmShipment shipment = shipmentMapper.selectDetail(id);
        shipment.setTracks(trackMapper.selectByShipment(id));
        return shipment;
    }

    @Transactional
    public Long create(ShipmentRequest req) {
        // 按出库单的数据权限读取
        ScmTradeDoc doc = tradeDocService.detail(TradeKind.SALES_OUT, req.tradeDocId());
        if (shipmentMapper.exists(Wrappers.<ScmShipment>lambdaQuery().eq(ScmShipment::getTradeDocId, doc.getId()))) {
            throw new BizException("scm.error.salesDeliveryAlreadyHasShipment", doc.getDocNo());
        }
        LoginUser user = SecurityUtils.getLoginUser();
        ScmShipment shipment = new ScmShipment();
        shipment.setShipNo(docNoService.next(ScmDocNos.SHIPMENT));
        shipment.setTradeDocId(doc.getId());
        shipment.setCustomerId(doc.getPartnerId());
        fill(shipment, req);
        if (hasFreight(doc)) {
            // 运费已在出库单登记：带出出库单的运费，发运单上不能修改
            shipment.setFreight(doc.getFreight());
            shipment.setFreightBearer(doc.getFreightBearer());
            shipment.setCarrierSupplierId(doc.getCarrierSupplierId());
        } else {
            checkFreight(shipment);
        }
        shipment.setStatus(PENDING);
        shipment.setDeptId(user.deptId());
        shipmentMapper.insert(shipment);
        addTrack(shipment.getId(), PENDING, "创建发运单，出库单 " + doc.getDocNo()); // i18n-ignore
        return shipment.getId();
    }

    /** 已签收的不能修改 */
    public void update(Long id, ShipmentRequest req) {
        ScmShipment old = getAccessible(id);
        if (old.getStatus() == SIGNED) {
            throw new BizException("scm.error.shipmentHasSignedCannotModified");
        }
        ScmShipment shipment = new ScmShipment();
        fill(shipment, req);
        if (freightOnDoc(old)) {
            // 运费已在出库单登记：保持带出的运费不变
            shipment.setFreight(old.getFreight());
            shipment.setFreightBearer(old.getFreightBearer());
            shipment.setCarrierSupplierId(old.getCarrierSupplierId());
        }
        boolean billed = old.getFreightBillId() != null || old.getFreightArBillId() != null || freightOnDoc(old);
        if (!billed) {
            checkFreight(shipment);
        }
        if (billed && (!Objects.equals(old.getCarrierSupplierId(), shipment.getCarrierSupplierId())
                || compare(old.getFreight(), shipment.getFreight()) != 0 || old.getFreightBearer() != shipment.getFreightBearer())) {
            throw new BizException("scm.error.freightPayableHasGeneratedFreightCarrier");
        }
        if (old.getStatus().isInTransit()) {
            if (req.trackingNo() == null && Objects.equals(old.getCarrier(), shipment.getCarrier())) {
                shipment.setTrackingNo(old.getTrackingNo());
            }
            checkTrackingNo(shipment.getCarrier(), shipment.getTrackingNo());
        }
        shipmentMapper.update(Wrappers.<ScmShipment>lambdaUpdate()
                .set(ScmShipment::getCarrier, shipment.getCarrier())
                .set(ScmShipment::getCarrierSupplierId, shipment.getCarrierSupplierId())
                .set(ScmShipment::getTrackingNo, shipment.getTrackingNo())
                .set(ScmShipment::getFreight, shipment.getFreight())
                .set(ScmShipment::getFreightBearer, shipment.getFreightBearer())
                .set(ScmShipment::getReceiver, shipment.getReceiver())
                .set(ScmShipment::getPhone, shipment.getPhone())
                .set(ScmShipment::getAddress, shipment.getAddress())
                .set(ScmShipment::getRemark, shipment.getRemark())
                .set(ScmShipment::getUpdateTime, LocalDateTime.now())
                .eq(ScmShipment::getId, id));
    }

    private static void checkTrackingNo(String carrier, String trackingNo) {
        if (!SELF_CARRIER.equals(carrier) && !StringUtils.hasText(trackingNo)) {
            throw new BizException("scm.error.enterTrackingNo");
        }
    }

    /** 发货：待发运或异常 → 运输中，自提 / 自送可不填运单号。 */
    @Transactional
    public void ship(Long id, ShipmentActionRequest req) {
        ScmShipment shipment = getAccessible(id);
        String trackingNo = StringUtils.hasText(req.trackingNo()) ? req.trackingNo().trim() : shipment.getTrackingNo();
        checkTrackingNo(shipment.getCarrier(), trackingNo);
        boolean onDoc = freightOnDoc(shipment);
        if (shipment.getStatus() == PENDING && !onDoc) {
            checkFreight(shipment);
        }
        LocalDate date = req.date() == null ? LocalDate.now() : req.date();
        transit(shipment, Set.of(PENDING, EXCEPTION), SHIPPED, w -> w
                .set(ScmShipment::getTrackingNo, trackingNo)
                .set(ScmShipment::getShipDate, shipment.getStatus() == PENDING ? date : shipment.getShipDate()));
        String content = shipment.getStatus() == PENDING ? "已发货" : "异常已处理，继续运输"; // i18n-ignore
        if (StringUtils.hasText(trackingNo)) {
            content += "，运单号 " + trackingNo; // i18n-ignore
        }
        addTrack(id, SHIPPED, StringUtils.hasText(req.content()) ? req.content().trim() : content);
        // 首次发货：运费生成承运商应付单；客户承担的运费（代垫）另生成客户应收单（客户承担时必有承运商，见 checkFreight）。
        // 运费已在出库单登记的，出库单审核时已生成运费单据，不再重复生成
        FreightBearer bearer = shipment.getFreightBearer() == null ? FreightBearer.COMPANY : shipment.getFreightBearer();
        if (shipment.getStatus() == PENDING && !onDoc && hasFreight(shipment) && shipment.getCarrierSupplierId() != null) {
            eventPublisher.publishEvent(new ShipmentShippedEvent(id, shipment.getShipNo(), shipment.getCarrierSupplierId(),
                    shipment.getFreight(), date, shipment.getDeptId(), shipment.getCustomerId(), bearer));
        }
    }

    /** 添加物流动态：运输中、异常时 */
    public void track(Long id, ShipmentActionRequest req) {
        ScmShipment shipment = getAccessible(id);
        if (!StringUtils.hasText(req.content())) {
            throw new BizException("scm.error.enterTrackingUpdate");
        }
        if (!shipment.getStatus().isInTransit()) {
            throw new BizException("scm.error.trackingUpdatesOnlyAddedShipmentsTransit");
        }
        addTrack(id, shipment.getStatus(), req.content().trim());
    }

    /** 标记异常：运输中 → 异常 */
    @Transactional
    public void exception(Long id, ShipmentActionRequest req) {
        ScmShipment shipment = getAccessible(id);
        if (!StringUtils.hasText(req.content())) {
            throw new BizException("scm.error.enterExceptionDescription");
        }
        transit(shipment, Set.of(SHIPPED), EXCEPTION, w -> { });
        addTrack(id, EXCEPTION, req.content().trim());
    }

    /** 签收：运输中、异常 → 已签收 */
    @Transactional
    public void sign(Long id, ShipmentActionRequest req) {
        ScmShipment shipment = getAccessible(id);
        LocalDate date = req.date() == null ? LocalDate.now() : req.date();
        transit(shipment, ShipmentStatus.IN_TRANSIT, SIGNED, w -> w.set(ScmShipment::getSignDate, date));
        addTrack(id, SIGNED, StringUtils.hasText(req.content()) ? req.content().trim() : "客户已签收"); // i18n-ignore
    }

    /** 只能删除待发运的 */
    @Transactional
    public void delete(List<Long> ids) {
        for (Long id : ids) {
            if (getAccessible(id).getStatus() != PENDING) {
                throw new BizException("scm.error.onlyShipmentsPendingDispatchDeleted");
            }
        }
        trackMapper.delete(Wrappers.<ScmShipmentTrack>lambdaQuery().in(ScmShipmentTrack::getShipmentId, ids));
        shipmentMapper.deleteByIds(ids);
    }

    /**
     * 记录发运单运费生成的承运商应付单。由财务模块在处理 {@link ShipmentShippedEvent} 时调用，与发货在同一事务
     */
    public void bindFreightBill(Long shipmentId, Long billId) {
        shipmentMapper.update(Wrappers.<ScmShipment>lambdaUpdate().set(ScmShipment::getFreightBillId, billId)
                .eq(ScmShipment::getId, shipmentId));
    }

    /**
     * 记录客户承担运费（代垫）生成的客户应收单。由财务模块在处理 {@link ShipmentShippedEvent} 时调用，与发货在同一事务
     */
    public void bindFreightArBill(Long shipmentId, Long billId) {
        shipmentMapper.update(Wrappers.<ScmShipment>lambdaUpdate().set(ScmShipment::getFreightArBillId, billId)
                .eq(ScmShipment::getId, shipmentId));
    }

    /** 按发运单数据权限取主表记录，供关联业务读取。 */
    public ScmShipment getAccessible(Long id) {
        return DataScopes.require(SHIPMENT_RULE, () -> shipmentMapper.selectById(id), "scm.error.shipmentDoesNotExistAccessDenied");
    }

    private void transit(ScmShipment shipment, Set<ShipmentStatus> from, ShipmentStatus to,
                         Consumer<LambdaUpdateWrapper<ScmShipment>> extra) {
        if (!from.contains(shipment.getStatus())) {
            throw new BizException("scm.error.operationNotAllowedShipmentSCurrent");
        }
        if (!StatusTransitions.tryChange(shipmentMapper, ScmShipment::getId, shipment.getId(), ScmShipment::getStatus,
                shipment.getStatus(), to, w -> extra.accept(w.set(ScmShipment::getUpdateTime, LocalDateTime.now())))) {
            throw new BizException("scm.error.shipmentStatusHasChangedRefresh");
        }
    }

    private void addTrack(Long shipmentId, ShipmentStatus status, String content) {
        ScmShipmentTrack track = new ScmShipmentTrack();
        track.setShipmentId(shipmentId);
        track.setTrackTime(LocalDateTime.now());
        track.setStatus(status);
        track.setContent(content);
        trackMapper.insert(track);
    }

    /**
     * 客户承担（代垫）运费时必须指定承运商（运费结算供应商）：代垫运费科目由客户应收（贷方）和承运商应付（借方）对冲，
     * 只有应收没有应付会在代垫运费科目留下贷方余额。现场用现金付给承运商的，也应建一个承运商供应商，付款时核销其应付单。
     * 本公司承担时可以不选（不生成应付，运费另行登记费用支出）
     */
    private static void checkFreight(ScmShipment shipment) {
        if (shipment.getFreightBearer() == FreightBearer.CUSTOMER && hasFreight(shipment) && shipment.getCarrierSupplierId() == null) {
            throw new BizException("scm.error.customerFreightRequiresCarrier");
        }
    }

    private static boolean hasFreight(ScmShipment shipment) {
        return shipment.getFreight() != null && shipment.getFreight().signum() > 0;
    }

    private static boolean hasFreight(ScmTradeDoc doc) {
        return doc.getFreight() != null && doc.getFreight().signum() > 0;
    }

    /** 运费是否已在销售出库单登记（发运单的运费从出库单带出，只读） */
    private boolean freightOnDoc(ScmShipment shipment) {
        ScmTradeDoc doc = tradeDocMapper.selectById(shipment.getTradeDocId());
        return doc != null && hasFreight(doc);
    }

    private static int compare(BigDecimal a, BigDecimal b) {
        return Decimals.nz(a).compareTo(Decimals.nz(b));
    }

    private static void fill(ScmShipment shipment, ShipmentRequest req) {
        shipment.setCarrier(req.carrier());
        shipment.setTrackingNo(StringUtils.hasText(req.trackingNo()) ? req.trackingNo().trim() : null);
        shipment.setFreight(req.freight());
        shipment.setCarrierSupplierId(req.carrierSupplierId());
        shipment.setFreightBearer(req.freightBearer() == null ? FreightBearer.COMPANY : req.freightBearer());
        shipment.setReceiver(req.receiver());
        shipment.setPhone(req.phone());
        shipment.setAddress(req.address());
        shipment.setRemark(req.remark());
    }
}
