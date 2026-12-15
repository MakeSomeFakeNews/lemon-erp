package com.lemon.erp.modules.scm.service;

import com.lemon.erp.framework.security.PermissionService;
import com.lemon.erp.framework.todo.TodoProvider;
import com.lemon.erp.modules.scm.model.DocIssueMine;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 首页待办：我负责的、我登记的未完成待处理事项（单据备注中标记的事项，如待维修、待补发、暂缓发货）
 */
@Component
@RequiredArgsConstructor
public class ScmDocIssueTodoProvider implements TodoProvider {

    private static final String LINK = "/scm/doc-issue?mine=";

    private final ScmDocNoteService docNoteService;
    private final PermissionService permissionService;

    @Override
    public List<TodoItem> todos(Long userId) {
        if (!permissionService.hasPerm("scm:docIssue:list")) {
            return List.of();
        }
        Map<String, Object> counts = docNoteService.todoCounts(userId);
        List<TodoItem> items = new ArrayList<>(2);
        long assigned = count(counts, "assigned");
        if (assigned > 0) {
            items.add(new TodoItem("scm", "scm.label.docIssuesAssignedToMe", assigned, LINK + DocIssueMine.ASSIGNED.name(), "warning"));
        }
        long created = count(counts, "created");
        if (created > 0) {
            items.add(new TodoItem("scm", "scm.label.docIssuesCreatedByMe", created, LINK + DocIssueMine.CREATED.name(), "info"));
        }
        return items;
    }

    private static long count(Map<String, Object> counts, String key) {
        Object v = counts == null ? null : counts.get(key);
        return v == null ? 0 : ((Number) v).longValue();
    }
}
