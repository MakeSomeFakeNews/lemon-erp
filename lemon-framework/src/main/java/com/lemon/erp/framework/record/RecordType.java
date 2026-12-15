package com.lemon.erp.framework.record;

import com.lemon.erp.framework.security.datascope.DataPermissionRule;

import java.util.function.LongFunction;
import java.util.function.Predicate;

/**
 * 业务记录类型：可挂附件、记录字段变更历史的单据或主数据，由业务模块通过 {@link RecordTypeProvider} 登记。
 * 附件、变更历史按这里的权限和数据权限校验访问
 *
 * @param code               类型编码，如 scm_purchase，前端 AttachmentPanel / ChangeLogPanel 的 biz-type
 * @param name               名称（消息键，由登记的模块声明，输出时 {@code Messages.get}）
 * @param viewPerm           查看变更历史、自定义字段（以及没有单独设置时的附件）需要的权限，多个用逗号分隔（有其一即可，如内部与供应商门户共用的单据）；
 *                           为空表示登录即可，由 loader 判断当前用户能否访问该记录（如通知公告只给接收人看）
 * @param editPerm           上传、删除附件（没有单独设置时）需要的权限，多个用逗号分隔
 * @param rule               业务记录的数据权限规则，为空不按数据权限过滤
 * @param loader             按 ID 读取业务记录（在数据权限规则下执行），返回 null 表示不存在或无权访问
 * @param attachmentViewPerm 附件单独的查看权限（如员工档案的证件、合同涉及隐私），为空时与 viewPerm 相同
 * @param attachmentEditPerm 附件单独的上传、删除、修改备注权限，为空时与 editPerm 相同
 * @param attachmentLock     业务记录（loader 的返回值）是否已锁定附件：锁定后（如单据已提交、审核、付款）仍可追加附件，
 *                           但只能删除、修改本人上传的附件，他人上传的作为审核依据保留；为空表示不锁定
 */
public record RecordType(String code, String name, String viewPerm, String editPerm,
                         DataPermissionRule rule, LongFunction<Object> loader,
                         String attachmentViewPerm, String attachmentEditPerm, Predicate<Object> attachmentLock) {

    public RecordType(String code, String name, String viewPerm, String editPerm, DataPermissionRule rule, LongFunction<Object> loader) {
        this(code, name, viewPerm, editPerm, rule, loader, null, null, null);
    }

    /**
     * 附件使用单独的权限（与变更历史、自定义字段分开），如只允许人事查看员工的证件、合同
     *
     * @param view 查看、下载附件的权限
     * @param edit 上传、删除附件、修改附件备注的权限
     */
    public RecordType withAttachmentPerms(String view, String edit) {
        return new RecordType(code, name, viewPerm, editPerm, rule, loader, view, edit, attachmentLock);
    }

    /**
     * 业务记录满足条件时锁定附件：仍可追加，只能删除、修改本人上传的附件（如报销单提交后，他人上传的票据不能删除）
     *
     * @param type   loader 返回的业务记录类型
     * @param locked 业务记录是否已锁定（如状态不是草稿）
     */
    public <T> RecordType lockAttachmentsWhen(Class<T> type, Predicate<T> locked) {
        return new RecordType(code, name, viewPerm, editPerm, rule, loader, attachmentViewPerm, attachmentEditPerm,
                record -> type.isInstance(record) && locked.test(type.cast(record)));
    }

    /** 业务记录是否已锁定附件 */
    public boolean attachmentLocked(Object record) {
        return attachmentLock != null && record != null && attachmentLock.test(record);
    }

    /** 查看附件实际需要的权限 */
    public String attachmentView() {
        return attachmentViewPerm != null ? attachmentViewPerm : viewPerm;
    }

    /** 上传、删除附件实际需要的权限 */
    public String attachmentEdit() {
        return attachmentEditPerm != null ? attachmentEditPerm : editPerm;
    }
}
