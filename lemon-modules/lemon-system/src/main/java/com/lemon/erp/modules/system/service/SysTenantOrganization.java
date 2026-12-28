package com.lemon.erp.modules.system.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.enums.EnableStatus;
import com.lemon.erp.framework.security.PermissionService;
import com.lemon.erp.framework.security.datascope.DataScopeType;
import com.lemon.erp.framework.tenant.TenantContext;
import com.lemon.erp.framework.tenant.TenantInitializer;
import com.lemon.erp.modules.system.entity.SysDept;
import com.lemon.erp.modules.system.entity.SysRole;
import com.lemon.erp.modules.system.entity.SysRoleMenu;
import com.lemon.erp.modules.system.entity.SysTenant;
import com.lemon.erp.modules.system.entity.SysUser;
import com.lemon.erp.modules.system.mapper.SysDeptMapper;
import com.lemon.erp.modules.system.mapper.SysRoleMapper;
import com.lemon.erp.modules.system.mapper.SysRoleMenuMapper;
import com.lemon.erp.modules.system.mapper.SysUserMapper;
import com.lemon.erp.modules.system.mapper.SysUserRoleMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 租户的组织与角色：新租户开通根部门、租户管理员（角色编码 admin，菜单随套餐同步），复制平台的内置岗位角色，
 * 再由各模块的 {@link TenantInitializer} 初始化基础数据；套餐变化后同步角色的菜单
 */
@Component
@RequiredArgsConstructor
public class SysTenantOrganization {

    /** 新租户从平台复制的内置岗位角色（菜单取与套餐的交集） */
    static final List<String> BUILT_IN_ROLES = List.of(
            "common", "gm", "purchaser", "sales", "sales_mgr", "warehouse", "planner", "workshop", "quality", "accountant", "cashier", "hr", "pm",
            "staff", "supplier", "dealer");

    private final SysDeptMapper deptMapper;
    private final SysRoleMapper roleMapper;
    private final SysRoleMenuMapper roleMenuMapper;
    private final SysUserMapper userMapper;
    private final SysUserRoleMapper userRoleMapper;
    private final PasswordEncoder passwordEncoder;
    private final ObjectProvider<TenantInitializer> initializers;

    /** 在新租户的上下文和事务中写入组织、角色和各模块的基础数据，返回管理员用户 ID */
    public Long initialize(SysTenant tenant, Set<Long> menuIds) {
        Map<Long, Long> roleIdMap = new HashMap<>();
        Long adminUserId = initOrganization(tenant, menuIds, roleIdMap);
        TenantInitializer.Context context = new TenantInitializer.Context(tenant.getId(), tenant.getName(),
                Set.copyOf(menuIds), Map.copyOf(roleIdMap), tenant.getBaseCurrency());
        initializers.orderedStream().forEach(i -> i.initialize(context));
        return adminUserId;
    }

    /** 使角色的菜单与套餐一致：租户管理员为套餐的全部菜单，其他角色去掉套餐之外的菜单；在该租户的数据库中执行 */
    @Transactional
    public void syncMenus(Long tenantId, Set<Long> menuIds) {
        TenantContext.runAs(tenantId, () -> {
            List<SysRole> roles = roleMapper.selectList(Wrappers.<SysRole>lambdaQuery().select(SysRole::getId, SysRole::getCode));
            if (roles.isEmpty()) {
                return;
            }
            roleMenuMapper.delete(Wrappers.<SysRoleMenu>lambdaQuery()
                    .in(SysRoleMenu::getRoleId, roles.stream().map(SysRole::getId).toList())
                    .notIn(!menuIds.isEmpty(), SysRoleMenu::getMenuId, menuIds));
            roles.stream().filter(r -> PermissionService.ADMIN_ROLE.equals(r.getCode())).forEach(r -> {
                Set<Long> current = roleMenuMapper.selectList(Wrappers.<SysRoleMenu>lambdaQuery().eq(SysRoleMenu::getRoleId, r.getId()))
                        .stream().map(SysRoleMenu::getMenuId).collect(Collectors.toSet());
                if (current.equals(menuIds)) {
                    return;
                }
                roleMenuMapper.delete(Wrappers.<SysRoleMenu>lambdaQuery().eq(SysRoleMenu::getRoleId, r.getId()));
                if (!menuIds.isEmpty()) {
                    roleMenuMapper.insertBatch(r.getId(), menuIds);
                }
            });
        });
    }

    /** 新租户的根部门、租户管理员角色和账号、内置岗位角色；返回管理员用户 ID */
    private Long initOrganization(SysTenant tenant, Set<Long> menuIds, Map<Long, Long> roleIdMap) {
        SysDept dept = new SysDept();
        dept.setParentId(0L);
        dept.setName(tenant.getName());
        dept.setSort(1);
        dept.setStatus(EnableStatus.ENABLED);
        deptMapper.insert(dept);

        SysRole adminRole = new SysRole();
        adminRole.setName("租户管理员"); // i18n-ignore 新租户的数据
        adminRole.setCode(PermissionService.ADMIN_ROLE);
        adminRole.setSort(1);
        adminRole.setDataScope(DataScopeType.ALL.code());
        adminRole.setStatus(EnableStatus.ENABLED);
        adminRole.setRemark("拥有套餐内的全部权限，菜单随套餐自动调整"); // i18n-ignore 新租户的数据
        roleMapper.insert(adminRole);
        if (!menuIds.isEmpty()) {
            roleMenuMapper.insertBatch(adminRole.getId(), menuIds);
        }

        SysUser admin = new SysUser();
        admin.setDeptId(dept.getId());
        admin.setUsername(tenant.getAdminUsername().trim());
        admin.setNickname("管理员"); // i18n-ignore 新租户的数据
        admin.setPassword(passwordEncoder.encode(tenant.getAdminPassword()));
        admin.setPwdUpdateTime(LocalDateTime.now());
        admin.setPwdReset(1);
        admin.setStatus(EnableStatus.ENABLED);
        admin.setPhone(tenant.getContactPhone());
        userMapper.insert(admin);
        userRoleMapper.insertBatch(admin.getId(), List.of(adminRole.getId()));

        dept.setLeaderUserId(admin.getId());
        deptMapper.updateById(dept);

        copyBuiltInRoles(menuIds, roleIdMap);
        return admin.getId();
    }

    private void copyBuiltInRoles(Set<Long> menuIds, Map<Long, Long> roleIdMap) {
        record Template(SysRole role, List<Long> menuIds) {
        }
        List<Template> templates = TenantContext.callAs(TenantContext.PLATFORM_TENANT_ID, () -> {
            List<SysRole> roles = roleMapper.selectList(Wrappers.<SysRole>lambdaQuery()
                    .in(SysRole::getCode, BUILT_IN_ROLES).orderByAsc(SysRole::getSort));
            Map<Long, List<Long>> menus = roles.isEmpty() ? Map.of() : roleMenuMapper.selectList(
                            Wrappers.<SysRoleMenu>lambdaQuery().in(SysRoleMenu::getRoleId, roles.stream().map(SysRole::getId).toList()))
                    .stream().collect(Collectors.groupingBy(SysRoleMenu::getRoleId,
                            Collectors.mapping(SysRoleMenu::getMenuId, Collectors.toList())));
            return roles.stream().map(r -> new Template(r, menus.getOrDefault(r.getId(), List.of()))).toList();
        });
        for (Template t : templates) {
            Long platformRoleId = t.role().getId();
            SysRole role = TenantInitializer.asNew(t.role());
            // 自定义数据权限关联的是平台的部门，新租户改为本部门
            if (Objects.equals(role.getDataScope(), DataScopeType.CUSTOM.code())) {
                role.setDataScope(DataScopeType.DEPT.code());
            }
            roleMapper.insert(role);
            roleIdMap.put(platformRoleId, role.getId());
            List<Long> granted = t.menuIds().stream().filter(menuIds::contains).toList();
            if (!granted.isEmpty()) {
                roleMenuMapper.insertBatch(role.getId(), granted);
            }
        }
    }
}
