package com.lemon.erp.modules.mes.service;

import com.lemon.erp.framework.security.PermissionService;
import com.lemon.erp.framework.todo.TodoProvider;
import com.lemon.erp.modules.mes.mapper.MesTodoMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 首页待办：按权限返回本模块的待处理事项
 */
@Component
@RequiredArgsConstructor
public class MesTodoProvider implements TodoProvider {

    private static final List<Def> DEFS = List.of(
            new Def("supplementToIssue", "mes:supplement:issue", "mes.label.supplementPendingIssue", "/mes/supplement", "warning"),
            new Def("woOverdue", "mes:wo:list", "mes.label.workOrderOverdue", "/mes/wo", "danger"),
            new Def("qcPending", "mes:qc:edit", "mes.label.inspectionPending", "/qms/inspection?status=PENDING", "warning"),
            new Def("qcDraft", "mes:qc:edit", "mes.label.inspectionPendingConfirm", "/qms/inspection?status=DRAFT", "info"),
            new Def("ncrOpen", "qms:ncr:edit", "mes.label.ncrPendingReview", "/qms/ncr", "warning"),
            new Def("capaOverdue", "qms:capa:edit", "mes.label.capaOverdue", "/qms/capa", "danger"),
            new Def("maintainDue", "mes:maintain:handle", "mes.label.maintenanceDue", "/mes/maintenance", "warning")
    );

    private final MesTodoMapper todoMapper;
    private final PermissionService permissionService;
    private final MesEquipmentCheckService checkService;

    @Override
    public List<TodoItem> todos(Long userId) {
        List<TodoItem> items = new ArrayList<>();
        if (permissionService.hasPerm("mes:eqCheck:add")) {
            // 按工作日历判断当天是否需要点检，不在 SQL 中统计
            int unchecked = checkService.unchecked().size();
            if (unchecked > 0) {
                items.add(new TodoItem("mes", "mes.label.equipmentUnchecked", unchecked, "/mes/equipment-check", "warning"));
            }
        }
        if (DEFS.stream().noneMatch(d -> permissionService.hasPerm(d.perm()))) {
            return items;
        }
        LocalDate today = LocalDate.now();
        Map<String, Object> counts = todoMapper.selectCounts(userId, today, today.plusDays(1), today.plusDays(15), today.plusDays(30));
        for (Def d : DEFS) {
            Object v = counts == null ? null : counts.get(d.key());
            long count = v == null ? 0 : ((Number) v).longValue();
            if (count > 0 && permissionService.hasPerm(d.perm())) {
                items.add(new TodoItem("mes", d.title(), count, d.link(), d.level()));
            }
        }
        return items;
    }

    private record Def(String key, String perm, String title, String link, String level) {
    }
}
