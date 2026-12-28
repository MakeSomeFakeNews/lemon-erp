package com.lemon.erp.modules.workflow.service;

import com.lemon.erp.framework.tenant.database.TenantDataCopier;
import com.lemon.erp.framework.tenant.database.TenantDataTransfer;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 迁移流程引擎的数据：流程定义（部署、BPMN、设计 JSON）、流程实例（运行中的待办和历史审批记录），ID 不变，
 * 迁移后未完成的审批可以继续。引擎没有跨库搬运的接口，这里直接按表复制；
 * 只包含本系统用到的表（没有定时器、异步任务、子流程调用，见 BpmnModelConverter），按外键的依赖顺序写入，删除时相反。
 * 升级 Flowable 大版本、使用新的节点类型时要核对这里的表
 */
@Component
public class WfTenantDataTransfer implements TenantDataTransfer {

    private static final String TENANT = "TENANT_ID_";
    private static final String ID = "ID_";
    private static final String INSTANCE = "PROC_INST_ID_";
    private static final String BYTES = "ACT_GE_BYTEARRAY";
    private static final String EXECUTION = "ACT_RU_EXECUTION";
    /** 流程实例从属的表，都有 PROC_INST_ID_ */
    private static final List<String> RUNTIME = List.of("ACT_RU_TASK", "ACT_RU_VARIABLE", "ACT_RU_IDENTITYLINK", "ACT_RU_ACTINST",
            "ACT_RU_EVENT_SUBSCR");
    private static final List<String> HISTORY = List.of("ACT_HI_TASKINST", "ACT_HI_ACTINST", "ACT_HI_VARINST", "ACT_HI_IDENTITYLINK",
            "ACT_HI_COMMENT", "ACT_HI_ATTACHMENT", "ACT_HI_DETAIL");
    /** 任务的候选人等：只记录任务，没有 PROC_INST_ID_ */
    private static final List<String> TASK_LINKS = List.of("ACT_RU_IDENTITYLINK", "ACT_HI_IDENTITYLINK");

    @Override
    public void copy(TenantDataCopier copier) {
        String tenant = String.valueOf(copier.tenantId());
        copier.copyTable("ACT_RE_DEPLOYMENT", TENANT, tenant, ID, page -> copier.copyIn(BYTES, "DEPLOYMENT_ID_", values(page, "id_")));
        copier.copyTable("ACT_RE_PROCDEF", TENANT, tenant, ID);
        // 历史级别为 audit，每个流程实例（包括运行中的）都有历史记录
        copier.copyTable("ACT_HI_PROCINST", TENANT, tenant, ID, page -> {
            List<Object> instances = values(page, "id_");
            copier.write(EXECUTION, parentsFirst(copier.read(EXECUTION, INSTANCE, instances)));
            Stream.concat(RUNTIME.stream(), HISTORY.stream()).forEach(table -> {
                List<Map<String, Object>> rows = copier.read(table, INSTANCE, instances);
                copier.copyIn(BYTES, ID, values(rows, "bytearray_id_"));
                copier.write(table, rows);
            });
            List<Object> tasks = values(copier.read("ACT_HI_TASKINST", INSTANCE, instances), "id_");
            TASK_LINKS.forEach(table -> copier.write(table, taskLinks(copier, table, tasks)));
        });
    }

    @Override
    public void purge(TenantDataCopier copier) {
        String tenant = String.valueOf(copier.tenantId());
        copier.forEachPage("ACT_HI_PROCINST", TENANT, tenant, ID, page -> {
            List<Object> instances = values(page, "id_");
            List<Object> tasks = values(copier.read("ACT_HI_TASKINST", INSTANCE, instances), "id_");
            TASK_LINKS.forEach(table -> copier.purgeIn(table, ID, values(taskLinks(copier, table, tasks), "id_")));
            List<String> tables = new ArrayList<>(HISTORY);
            tables.addAll(RUNTIME);
            // 任务被身份关联引用，最后删除
            tables.remove("ACT_RU_TASK");
            tables.add("ACT_RU_TASK");
            for (String table : tables) {
                List<Object> bytes = values(copier.read(table, INSTANCE, instances), "bytearray_id_");
                copier.purgeIn(table, INSTANCE, instances);
                copier.purgeIn(BYTES, ID, bytes);
            }
            List<Map<String, Object>> executions = parentsFirst(copier.read(EXECUTION, INSTANCE, instances));
            for (int i = executions.size() - 1; i >= 0; i--) {
                copier.purgeIn(EXECUTION, ID, List.of(executions.get(i).get("id_")));
            }
            copier.purgeIn("ACT_HI_PROCINST", ID, instances);
        });
        copier.purgeTable("ACT_RE_PROCDEF", TENANT, tenant);
        copier.forEachPage("ACT_RE_DEPLOYMENT", TENANT, tenant, ID, page -> {
            copier.purgeIn(BYTES, "DEPLOYMENT_ID_", values(page, "id_"));
            copier.purgeIn("ACT_RE_DEPLOYMENT", ID, values(page, "id_"));
        });
    }

    private static List<Map<String, Object>> taskLinks(TenantDataCopier copier, String table, Collection<Object> tasks) {
        return copier.read(table, "TASK_ID_", tasks).stream().filter(r -> r.get("proc_inst_id_") == null).toList();
    }

    /** 执行实例引用自己的上级，上级必须先写入 */
    static List<Map<String, Object>> parentsFirst(List<Map<String, Object>> executions) {
        Map<Object, Map<String, Object>> byId = executions.stream().collect(Collectors.toMap(e -> e.get("id_"), e -> e));
        return executions.stream().sorted(Comparator.comparingInt(e -> depth(e, byId))).toList();
    }

    private static int depth(Map<String, Object> execution, Map<Object, Map<String, Object>> byId) {
        int depth = 0;
        for (Map<String, Object> e = byId.get(execution.get("parent_id_")); e != null; e = byId.get(e.get("parent_id_"))) {
            depth++;
        }
        return depth;
    }

    private static List<Object> values(List<Map<String, Object>> rows, String column) {
        return rows.stream().map(r -> r.get(column)).filter(Objects::nonNull).toList();
    }
}
