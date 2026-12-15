package com.lemon.erp.modules.system.service;

import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.i18n.Messages;
import com.lemon.erp.framework.record.RecordType;
import com.lemon.erp.framework.record.RecordTypeProvider;
import com.lemon.erp.framework.security.PermissionService;
import com.lemon.erp.framework.security.datascope.DataScopes;
import com.lemon.erp.framework.workflow.FlowApi;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 业务记录（附件、变更历史）的访问校验：业务类型登记的功能权限 + 业务记录的数据权限
 */
@Service
@RequiredArgsConstructor
public class SysRecordAccessService {

    private final PermissionService permissionService;
    private final List<RecordTypeProvider> providers;
    /** 工作流模块提供；审批人没有单据查看权限时按是否参与审批判断能否查看附件 */
    private final ObjectProvider<FlowApi> flowApi;

    private volatile Map<String, RecordType> types;

    public RecordType type(String code) {
        RecordType type = code == null ? null : typeMap().get(code);
        if (type == null) {
            throw new BizException("system.error.unsupportedBusinessType");
        }
        return type;
    }

    /** 全部业务类型（登记顺序） */
    public List<RecordType> types() {
        return List.copyOf(typeMap().values());
    }

    private Map<String, RecordType> typeMap() {
        if (types == null) {
            Map<String, RecordType> map = new LinkedHashMap<>();
            providers.forEach(p -> p.recordTypes().forEach(t -> map.put(t.code(), t)));
            types = map;
        }
        return types;
    }

    /**
     * @param write true 校验修改权限，false 校验查看权限
     * @param what  提示中访问内容（如「附件」）的消息键
     */
    public void check(String bizType, Long bizId, boolean write, String what) {
        RecordType type = type(bizType);
        check(type, bizId, write ? type.editPerm() : type.viewPerm(), write, what);
    }

    /**
     * 附件的访问校验：业务类型设置了附件单独的权限时按其校验（如员工档案），否则与 {@link #check} 相同。
     * 查看时，没有查看权限但参与过单据审批流程（发起、审批、抄送，流程登记了单据类型）的用户也可以查看，不受数据权限限制
     *
     * @return 业务记录（loader 的返回值）
     */
    public Object checkAttachment(String bizType, Long bizId, boolean write) {
        RecordType type = type(bizType);
        String perm = write ? type.attachmentEdit() : type.attachmentView();
        if (write || bizId == null) {
            return check(type, bizId, perm, write, "system.label.attachments");
        }
        // 参与过该单据审批的人可以查看附件：没有查看权限、或有权限但单据不在数据权限范围内时都适用
        try {
            return check(type, bizId, perm, false, "system.label.attachments");
        } catch (BizException e) {
            if (!isFlowParticipant(type, bizId)) {
                throw e;
            }
            Object record = type.loader().apply(bizId);
            if (record == null) {
                throw e;
            }
            return record;
        }
    }

    private boolean isFlowParticipant(RecordType type, long bizId) {
        FlowApi api = flowApi.getIfAvailable();
        return api != null && api.isParticipant(type.code(), bizId);
    }

    /** 是否有其中一个权限（逗号分隔）；为空表示登录即可 */
    public boolean hasAny(String perm) {
        return !StringUtils.hasText(perm) || Arrays.stream(perm.split(",")).map(String::trim).anyMatch(permissionService::hasPerm);
    }

    private Object check(RecordType type, Long bizId, String perm, boolean write, String what) {
        if (bizId == null) {
            throw new BizException("system.error.unsupportedBusinessType");
        }
        // 权限为空表示登录即可，由 loader 按业务规则判断能否访问（如通知公告只能看发给自己的）
        if (!hasAny(perm)) {
            if (write) {
                throw new BizException("system.error.noPermissionModify", Messages.get(type.name()), Messages.get(what));
            }
            throw new BizException("system.error.noPermissionView", Messages.get(type.name()), Messages.get(what));
        }
        Supplier<Object> loader = () -> type.loader().apply(bizId);
        Object record = type.rule() == null ? loader.get() : DataScopes.load(type.rule(), loader);
        if (record == null) {
            throw new BizException("system.error.doesNotExistAccessDenied", Messages.get(type.name()));
        }
        return record;
    }
}
