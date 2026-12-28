package com.lemon.erp.modules.system.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.framework.data.Queries;
import com.lemon.erp.framework.file.FileStorageService;
import com.lemon.erp.framework.tenant.reset.TenantDataCleaner;
import com.lemon.erp.framework.tenant.reset.TenantResetContext;
import com.lemon.erp.framework.tenant.reset.TenantTable;
import com.lemon.erp.modules.system.entity.SysAttachment;
import com.lemon.erp.modules.system.entity.SysDept;
import com.lemon.erp.modules.system.entity.SysImUser;
import com.lemon.erp.modules.system.entity.SysMiniappUser;
import com.lemon.erp.modules.system.entity.SysRoleDept;
import com.lemon.erp.modules.system.entity.SysUser;
import com.lemon.erp.modules.system.entity.SysUserRole;
import com.lemon.erp.modules.system.entity.SysUserSetting;
import com.lemon.erp.modules.system.mapper.SysAttachmentMapper;
import com.lemon.erp.modules.system.mapper.SysDeptMapper;
import com.lemon.erp.modules.system.mapper.SysImUserMapper;
import com.lemon.erp.modules.system.mapper.SysMiniappUserMapper;
import com.lemon.erp.modules.system.mapper.SysRoleDeptMapper;
import com.lemon.erp.modules.system.mapper.SysTenantDataMapper;
import com.lemon.erp.modules.system.mapper.SysUserMapper;
import com.lemon.erp.modules.system.mapper.SysUserRoleMapper;
import com.lemon.erp.modules.system.mapper.SysUserSettingMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 账套初始化：系统模块（最后执行）。
 * <ul>
 *   <li>保留：角色与授权、内部用户账号及其第三方 / 小程序绑定和个人设置、业务字典、业务参数、打印模板、自定义字段定义、
 *       第三方集成配置、企业信息（菜单、系统字典、参数设置、编码规则是平台共享或由其他模块保留）</li>
 *   <li>业务数据：站内消息、通知公告；附件、变更历史、自定义字段值中属于业务单据的（附件同时删除文件）</li>
 *   <li>清除基础资料时：根部门以外的部门（用户改到根部门，角色的自定义数据权限去掉这些部门）、部门与第三方平台的对应、
 *       供应商 / 经销商门户账号（随客户、供应商一起删除，连同角色关联和绑定），以及全部附件、变更历史、自定义字段值</li>
 * </ul>
 */
@Component
@Order(120)
@RequiredArgsConstructor
public class SysTenantDataCleaner implements TenantDataCleaner {

    /** 附件、门户账号每批处理的行数（分页查询上限 500） */
    private static final int PAGE = 500;

    private final SysTenantDataMapper mapper;
    private final SysAttachmentMapper attachmentMapper;
    private final SysDeptMapper deptMapper;
    private final SysUserMapper userMapper;
    private final SysUserRoleMapper userRoleMapper;
    private final SysRoleDeptMapper roleDeptMapper;
    private final SysImUserMapper imUserMapper;
    private final SysMiniappUserMapper miniappUserMapper;
    private final SysUserSettingMapper userSettingMapper;
    private final FileStorageService fileStorageService;
    private final TransactionTemplate transactionTemplate;

    @Override
    public List<TenantTable> tables() {
        return TenantTable.concat(
                TenantTable.business("sys_message", "sys_notice", "sys_notice_target", "sys_notice_recipient"),
                TenantTable.master("sys_im_dept"),
                TenantTable.keep("sys_role", "sys_dict_data", "sys_biz_rule", "sys_print_template", "sys_custom_field",
                        "sys_im_config", "sys_company"),
                TenantTable.custom("sys_dept", "sys_user", "sys_im_user", "sys_miniapp_user", "sys_user_setting",
                        "sys_attachment", "sys_change_log", "sys_custom_value"));
    }

    @Override
    public void clean(TenantResetContext context) {
        Set<String> keepTypes = context.isAll() ? Set.of() : context.masterRecordTypes();
        deleteAttachments(context, keepTypes);
        int n;
        do {
            n = mapper.deleteChangeLogs(context.tenantId(), keepTypes, TenantResetContext.BATCH);
            context.count("sys_change_log", n);
        } while (n >= TenantResetContext.BATCH);
        do {
            n = mapper.deleteCustomValues(context.tenantId(), keepTypes, TenantResetContext.BATCH);
            context.count("sys_custom_value", n);
        } while (n >= TenantResetContext.BATCH);
        context.deleteTables(this, mapper);
        if (context.isAll()) {
            deletePortalUsers(context);
            transactionTemplate.executeWithoutResult(s -> resetDepts(context));
        }
    }

    /** 每批取一页附件，先删记录（自动提交）再删文件；文件删除失败只留下孤立文件，不影响初始化 */
    private void deleteAttachments(TenantResetContext context, Set<String> keepTypes) {
        List<SysAttachment> page;
        do {
            page = Queries.limit(attachmentMapper, Wrappers.<SysAttachment>lambdaQuery()
                    .select(SysAttachment::getId, SysAttachment::getStorageId, SysAttachment::getStoragePath)
                    .notIn(!keepTypes.isEmpty(), SysAttachment::getBizType, keepTypes), PAGE);
            if (page.isEmpty()) {
                return;
            }
            context.count("sys_attachment", attachmentMapper.deleteByIds(page.stream().map(SysAttachment::getId).toList()));
            // 按每个附件所在的存储（本地磁盘或对象存储）删除文件
            page.stream().filter(a -> a.getStoragePath() != null)
                    .forEach(a -> fileStorageService.deleteAttachment(a.getStorageId(), a.getStoragePath()));
        } while (page.size() >= PAGE);
    }

    /** 供应商 / 经销商门户账号：与客户、供应商一起删除，每批一个事务 */
    private void deletePortalUsers(TenantResetContext context) {
        List<Long> ids;
        do {
            ids = Queries.limit(userMapper, Wrappers.<SysUser>lambdaQuery().select(SysUser::getId)
                            .and(w -> w.isNotNull(SysUser::getSupplierId).or().isNotNull(SysUser::getCustomerId)), PAGE)
                    .stream().map(SysUser::getId).toList();
            if (ids.isEmpty()) {
                return;
            }
            List<Long> batch = ids;
            transactionTemplate.executeWithoutResult(s -> {
                userRoleMapper.delete(Wrappers.<SysUserRole>lambdaQuery().in(SysUserRole::getUserId, batch));
                context.count("sys_im_user", imUserMapper.delete(Wrappers.<SysImUser>lambdaQuery().in(SysImUser::getUserId, batch)));
                context.count("sys_miniapp_user", miniappUserMapper.delete(
                        Wrappers.<SysMiniappUser>lambdaQuery().in(SysMiniappUser::getUserId, batch)));
                context.count("sys_user_setting", userSettingMapper.delete(
                        Wrappers.<SysUserSetting>lambdaQuery().in(SysUserSetting::getUserId, batch)));
                context.count("sys_user", userMapper.deleteByIds(batch));
            });
        } while (ids.size() >= PAGE);
    }

    /**
     * 只保留根部门：用户改到（第一个）根部门，角色的自定义数据权限去掉被删除的部门。
     * 按 ID 更新、删除：只有「不等于 / NOT IN」的条件会被防全表更新拦截（单租户模式没有租户条件）
     */
    private void resetDepts(TenantResetContext context) {
        List<SysDept> depts = deptMapper.selectList(Wrappers.<SysDept>lambdaQuery()
                .select(SysDept::getId, SysDept::getParentId, SysDept::getSort));
        List<Long> roots = depts.stream().filter(d -> Objects.equals(d.getParentId(), 0L))
                .sorted(Comparator.comparing(SysDept::getSort, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(SysDept::getId))
                .map(SysDept::getId).toList();
        List<Long> removed = depts.stream().map(SysDept::getId).filter(id -> !roots.contains(id)).toList();
        if (roots.isEmpty() || removed.isEmpty()) {
            return;
        }
        userMapper.update(Wrappers.<SysUser>lambdaUpdate().set(SysUser::getDeptId, roots.get(0))
                .in(SysUser::getDeptId, removed));
        roleDeptMapper.delete(Wrappers.<SysRoleDept>lambdaQuery().in(SysRoleDept::getDeptId, removed));
        context.count("sys_dept", deptMapper.deleteByIds(removed));
    }
}
