package com.lemon.erp.modules.fin.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.framework.dict.DictLookup;
import com.lemon.erp.framework.security.PermissionService;
import com.lemon.erp.modules.fin.dto.PosCheckout;
import com.lemon.erp.modules.fin.dto.SettlementItemRequest;
import com.lemon.erp.modules.fin.dto.SettlementRequest;
import com.lemon.erp.modules.fin.entity.FinBill;
import com.lemon.erp.modules.fin.mapper.FinBillMapper;
import com.lemon.erp.modules.fin.mapper.FinPosMapper;
import com.lemon.erp.modules.fin.model.BillKind;
import com.lemon.erp.modules.fin.model.BillSource;
import com.lemon.erp.modules.fin.model.SettleKind;
import com.lemon.erp.modules.scm.entity.ScmTradeDoc;
import com.lemon.erp.modules.scm.model.TradeKind;
import com.lemon.erp.modules.scm.service.ScmTradeDocService;
import com.lemon.erp.modules.scm.service.ScmTradeDraftService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** 记录已实际收到的款项，不发起第三方扣款。直接开单、扣库存、生成应收和逐笔核销同一事务。 */
@Service
@RequiredArgsConstructor
public class FinPosService {
    private final ScmTradeDocService sales;
    private final ScmTradeDraftService drafts;
    private final FinBillMapper bills;
    private final FinSettlementService settlements;
    private final FinPosMapper pos;
    private final PermissionService permissions;
    private final DictLookup dict;

    @Transactional
    public PosCheckout.Ticket checkout(PosCheckout req) {
        if (!req.sale().direct() || req.sale().hasFreight()) throw new BizException("fin.error.posDirect");
        if (drafts.enabled() && !permissions.hasPerm("scm:salesOut:post")) throw new BizException("fin.error.posPost");
        if (settlements.draftEnabled() && !permissions.hasPerm("fin:receipt:confirm")) {
            throw new BizException("fin.error.noPermissionConfirmSettlement");
        }
        if (pos.findCheckout(req.checkoutKey()) != null) throw new BizException("fin.error.posDuplicate");
        for (var p : req.payments()) dict.check("fin_settle_method", p.method(), "fin.label.settleMethod");
        Long docId = sales.create(TradeKind.SALES_OUT, req.sale());
        FinBill bill = bills.selectOne(Wrappers.<FinBill>lambdaQuery().eq(FinBill::getKind, BillKind.AR)
                .eq(FinBill::getSourceType, BillSource.SALES_OUT).eq(FinBill::getSourceId, docId));
        BigDecimal received = Decimals.sum(req.payments(), PosCheckout.Payment::amount);
        if (bill == null || bill.getAmount().compareTo(received) != 0) throw new BizException("fin.error.posAmount");
        List<PosCheckout.Link> links = new ArrayList<>();
        for (var p : req.payments()) {
            Long id = settlements.create(new SettlementRequest(SettleKind.RECEIPT, bill.getPartnerId(), bill.getBillDate(),
                    p.accountId(), p.method(), null, List.of(new SettlementItemRequest(bill.getId(), p.amount())),
                    null, p.amount(), false, null, true));
            links.add(new PosCheckout.Link(links.size() + 1, id));
        }
        try {
            pos.insertLinks(req.checkoutKey(), docId, links);
        } catch (DuplicateKeyException e) {
            throw new BizException("fin.error.posDuplicate");
        }
        return ticket(docId);
    }

    public PosCheckout.Ticket ticket(Long id) {
        ScmTradeDoc doc = sales.detail(TradeKind.SALES_OUT, id);
        var payments = pos.receipts(id);
        if (payments.isEmpty() || doc.getTotalAmount().compareTo(Decimals.sum(payments, PosCheckout.Receipt::amount)) != 0) {
            throw new BizException("fin.error.posNoTicket");
        }
        return new PosCheckout.Ticket(doc, payments);
    }
}
