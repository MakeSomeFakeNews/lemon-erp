package com.lemon.erp.modules.cad;

import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.framework.rule.BizRule;
import com.lemon.erp.framework.rule.BizRuleProvider;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.framework.tenant.TenantContext;
import com.lemon.erp.modules.scm.event.OrderStatusChangedEvent;
import com.lemon.erp.modules.scm.model.OrderDeletedEvent;
import com.lemon.erp.modules.scm.model.OrderKind;
import com.lemon.erp.modules.scm.model.OrderStatus;
import com.lemon.erp.modules.scm.service.ScmOrderService.SalesDraftEvent;
import com.lemon.erp.modules.scm.service.ScmOrderService.SalesEdited;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
@RequiredArgsConstructor
public class CadLifecycle implements BizRuleProvider {
    static final String KEY = "cad.enabled";
    private final JdbcTemplate db;

    public List<BizRule> rules() {
        return List.of(BizRule.bool(KEY, "scm.label.supplyChain", "CAD 智能拆料", false,
                "销售订单草稿按行选用。关闭时解除未审核绑定，已审核订单沿用专属用料。"));
    }

    public Set<String> publicKeys() { return Set.of(KEY); }
    static long tenant() { return TenantContext.currentOrPlatform(); }

    void log(long order, Long item, String action, String detail) {
        db.update("INSERT INTO cad_operation_log(tenant_id,order_id,item_id,action,detail,create_by) VALUES(?,?,?,?,?,?)",
                tenant(), order, item, action, detail, SecurityUtils.getUserIdOrNull());
    }

    @Override
    public void saved(String key, String value) {
        if (KEY.equals(key) && "true".equalsIgnoreCase(value) && CadLifecycle.class.getResource("/cad-worker.zip") == null)
            throw new BizException("当前构建未配置 CAD 解析依赖");
        if (!Boolean.parseBoolean(value)) {
            for (Long order : db.queryForList("""
                    SELECT o.id FROM scm_order o WHERE o.tenant_id=? AND o.status IN ('DRAFT','APPROVING')
                    AND EXISTS (SELECT 1 FROM cad_order_binding b WHERE b.tenant_id=o.tenant_id
                      AND b.order_id=o.id AND b.status<>'DETACHED') FOR UPDATE
                    """, Long.class, tenant())) detach(order, "DISABLE");
        }
    }

    private void detach(long order, String reason) {
        if (db.update("UPDATE cad_order_binding SET status='DETACHED',revision=revision+1 WHERE tenant_id=? AND order_id=? AND status<>'DETACHED'",
                tenant(),order)>0) {
            db.update("UPDATE scm_order_item SET cad_snapshot_id=NULL WHERE tenant_id=? AND order_id=?",tenant(),order);
            log(order,null,reason,"解除订单用料绑定");
        }
    }

    @EventListener
    public void deleted(OrderDeletedEvent event) {
        if (event.kind()==OrderKind.SALES) event.orderIds().forEach(id -> detach(id,"DELETE_ORDER"));
    }

    @EventListener
    public void status(OrderStatusChangedEvent event) {
        if (event.kind()!=OrderKind.SALES) return;
        long order=event.orderId();
        var snapshots=db.queryForList("""
                SELECT snapshot_id FROM cad_order_binding
                WHERE tenant_id=? AND order_id=? AND status='LOCKED' FOR UPDATE
                """,Long.class,tenant(),order);
        for (long snapshot:snapshots) {
            if (event.status()==OrderStatus.DRAFT && !db.queryForList(
                    "SELECT id FROM mes_work_order WHERE tenant_id=? AND cad_snapshot_id=? FOR UPDATE",
                    Long.class,tenant(),snapshot).isEmpty())
                throw new BizException("已生成专属工单，不能反审核");
            // 同一轮的共享原料也会受订单撤销影响，旧建议必须一起失效。
            for (long run:db.queryForList("SELECT run_id FROM mes_mrp_result WHERE tenant_id=? AND cad_snapshot_id=?",
                    Long.class,tenant(),snapshot)) {
                if (event.status()==OrderStatus.DRAFT && !db.queryForList(
                        "SELECT id FROM mes_mrp_result WHERE tenant_id=? AND run_id=? AND status='RELEASED' AND supply_type IN ('BUY','OUTSOURCE') FOR UPDATE",
                        Long.class,tenant(),run).isEmpty())
                    throw new BizException("专属用料所在运算已下达采购，请核对下游单据后走关闭流程");
                db.update("UPDATE mes_mrp_result SET status='EXPIRED' WHERE tenant_id=? AND run_id=? AND status='NEW'",tenant(),run);
            }
        }
        if (event.status()==OrderStatus.DRAFT) draft(new SalesDraftEvent(order,false));
    }

    @EventListener
    public void draft(SalesDraftEvent event) {
        long order=event.orderId();
        if (!event.submitting()) {
            if (db.update("UPDATE cad_order_binding SET status='PENDING',revision=revision+1 WHERE tenant_id=? AND order_id=? AND status='LOCKED'",
                    tenant(),order)>0) {
                db.update("UPDATE scm_order_item SET cad_snapshot_id=NULL WHERE tenant_id=? AND order_id=?",tenant(),order);
                log(order,null,"REOPEN","重新复核");
            }
            return;
        }
        var bindings=db.queryForList("""
                SELECT b.item_id,b.snapshot_id,b.status,s.order_qty,i.qty FROM cad_order_binding b
                LEFT JOIN cad_bom_snapshot s ON s.tenant_id=b.tenant_id AND s.id=b.snapshot_id AND s.binding_id=b.id
                LEFT JOIN scm_order_item i ON i.tenant_id=b.tenant_id AND i.id=b.item_id AND i.order_id=b.order_id
                    AND i.material_id=s.product_id
                WHERE b.tenant_id=? AND b.order_id=? AND b.status<>'DETACHED' FOR UPDATE
                """,tenant(),order);
        for (var row:bindings) {
            if (!"CONFIRMED".equals(row.get("status")) || row.get("qty")==null
                    || ((java.math.BigDecimal)row.get("qty")).compareTo((java.math.BigDecimal)row.get("order_qty"))!=0)
                throw new BizException("订单中有尚未复核的图纸用料，请先确认或取消该行拆料");
            db.update("UPDATE scm_order_item SET cad_snapshot_id=? WHERE tenant_id=? AND id=?",
                    row.get("snapshot_id"),tenant(),row.get("item_id"));
            log(order,((Number) row.get("item_id")).longValue(),"LOCK",row.get("snapshot_id").toString());
        }
        if (!bindings.isEmpty()) db.update("UPDATE cad_order_binding SET status='LOCKED' WHERE tenant_id=? AND order_id=? AND status='CONFIRMED'",tenant(),order);
    }

    // 订单保存会归档并重建所有行。按已核验的原行 ID 迁移草稿，永远不自动续用确认状态。
    @EventListener
    public void edited(SalesEdited event) {
        long order=event.orderId();
        var active=db.queryForList("SELECT item_id FROM cad_order_binding WHERE tenant_id=? AND order_id=? AND status<>'DETACHED' FOR UPDATE",
                Long.class,tenant(),order);
        if (active.isEmpty()) return;
        for (var old:event.previous()) {
            Long next = event.replacements().get(old.getId());
            if (!active.contains(old.getId())) continue;
            db.update("UPDATE cad_order_binding SET item_id=?,status=?,snapshot_id=NULL,revision=revision+1 WHERE tenant_id=? AND item_id=?",
                    next==null?old.getId():next,next==null?"DETACHED":"PENDING",tenant(),old.getId());
            log(order,old.getId(),"EDIT","重建明细 "+next);
        }
    }
}
