package com.lemon.erp.modules.crm.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.result.PageResult;
import com.lemon.erp.framework.data.ConcurrentInsert;
import com.lemon.erp.framework.org.UserLookup;
import com.lemon.erp.framework.security.LoginUser;
import com.lemon.erp.framework.security.PermissionService;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.framework.security.datascope.DataPermission;
import com.lemon.erp.modules.crm.dto.CrmAnalysis;
import com.lemon.erp.modules.crm.dto.CrmCustomerRequest;
import com.lemon.erp.modules.crm.entity.CrmContact;
import com.lemon.erp.modules.crm.entity.CrmCustomer;
import com.lemon.erp.modules.crm.mapper.CrmContactMapper;
import com.lemon.erp.modules.crm.mapper.CrmCustomerMapper;
import com.lemon.erp.modules.crm.model.CustomerStage;
import com.lemon.erp.modules.scm.entity.ScmCustomer;
import com.lemon.erp.modules.scm.event.CustomerContactChangedEvent;
import com.lemon.erp.modules.scm.service.ScmCustomerService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/**
 * 客户经营：客户主数据与供应链共用（scm_customer，编码、名称、等级、联系人、电话、地址、地区、税号、网站只存这一份），
 * CRM 补充负责人、行业、来源、客户阶段、跟进时间。客户资料的联系人即 CRM 的首要联系人，任一边修改都同步另一边。
 * 没有负责人的客户在「公海」中，销售可以领取；主管可以分配、转移或收回到公海。
 * 「团队客户」按负责人部门 + 负责人做数据权限过滤
 */
@Service
@RequiredArgsConstructor
public class CrmCustomerService {

    private final ConcurrentInsert concurrentInsert;
    private final CrmCustomerMapper customerMapper;
    private final CrmContactMapper contactMapper;
    private final ScmCustomerService scmCustomerService;
    private final UserLookup userLookup;
    private final PermissionService permissionService;

    /**
     * 我的客户 / 团队客户
     *
     * @param mine     只看我负责的
     * @param dueToday 只看今天及以前需要跟进的
     */
    @DataPermission(table = "crm_customer", deptColumn = "dept_id", userColumn = "owner_id")
    public PageResult<CrmCustomer> page(long current, long size, boolean mine, String keyword, String stage, String industry,
                                        String region, Long ownerId, boolean dueToday) {
        Page<CrmCustomer> page = Page.of(current, size);
        customerMapper.selectOwnedPage(page, mine ? SecurityUtils.getUserId() : ownerId, keyword, stage, industry, region,
                dueToday ? LocalDate.now().plusDays(1).atStartOfDay() : null);
        return PageResult.of(page);
    }

    /** 公海客户 */
    public PageResult<CrmCustomer> pool(long current, long size, String keyword, String stage, String industry, String region) {
        Page<CrmCustomer> page = Page.of(current, size);
        customerMapper.selectPoolPage(page, keyword, stage, industry, region);
        return PageResult.of(page);
    }

    public CrmCustomer detail(Long customerId) {
        CrmCustomer c = customerMapper.selectDetail(customerId);
        if (c == null) {
            throw new BizException("crm.error.customerDoesNotExist");
        }
        return c;
    }

    public CrmAnalysis.CustomerSummary summary(Long customerId) {
        detail(customerId);
        CrmAnalysis.CustomerSummary s = customerMapper.selectSummary(customerId, LocalDate.now().minusYears(1));
        // 关联供应商的应付（挂接应付）只给有应付查看权限的用户
        if (!permissionService.hasPerm("fin:ap:list")) {
            s.setLinkedApBalance(null);
        }
        return s;
    }

    /**
     * 新增客户：基本信息经供应链的客户服务写入客户主数据（填写了联系人时由 {@link #onCustomerContactChanged} 建立首要联系人），
     * 负责人为当前用户
     *
     * @return 客户 ID
     */
    @Transactional
    public Long create(CrmCustomerRequest req) {
        ScmCustomer sc = new ScmCustomer();
        fillScm(sc, req);
        scmCustomerService.create(sc);
        LoginUser user = SecurityUtils.getLoginUser();
        CrmCustomer x = newExt(sc.getId(), req);
        x.setOwnerId(user.userId());
        x.setDeptId(user.deptId());
        x.setClaimTime(LocalDateTime.now());
        customerMapper.insert(x);
        return sc.getId();
    }

    /**
     * 修改客户基本信息与经营信息：负责人本人或有修改权限。基本信息写回客户主数据（与「往来单位」是同一份，变更记录在客户资料的修改历史中），
     * 信用额度、账期、价格等级、渠道等交易条件不在此修改
     */
    @Transactional
    public void update(Long customerId, CrmCustomerRequest req) {
        CrmCustomer c = detail(customerId);
        checkOwnerOrPerm(c, "crm:customer:edit");
        ScmCustomer sc = scmCustomerService.get(customerId);
        String code = sc.getCode();
        fillScm(sc, req);
        if (!StringUtils.hasText(sc.getCode())) {
            sc.setCode(code);
        }
        scmCustomerService.update(customerId, sc);
        CrmCustomer x = ensure(customerId);
        CrmCustomer ext = newExt(customerId, req);
        customerMapper.update(Wrappers.<CrmCustomer>lambdaUpdate()
                .set(CrmCustomer::getIndustry, ext.getIndustry())
                .set(CrmCustomer::getSource, ext.getSource())
                .set(CrmCustomer::getStage, ext.getStage())
                .set(CrmCustomer::getUpdateTime, LocalDateTime.now())
                .eq(CrmCustomer::getId, x.getId()));
    }

    /** 分配 / 转移客户，ownerId 为空放回公海 */
    @Transactional
    public void assign(List<Long> customerIds, Long ownerId) {
        Long deptId = null;
        if (ownerId != null) {
            deptId = userLookup.requireActive(ownerId, "crm.error.ownerDoesNotExistDisabled").deptId();
        }
        for (Long id : customerIds) {
            detail(id);
            CrmCustomer x = ensure(id);
            customerMapper.update(Wrappers.<CrmCustomer>lambdaUpdate()
                    .set(CrmCustomer::getOwnerId, ownerId)
                    .set(CrmCustomer::getDeptId, deptId)
                    .set(CrmCustomer::getClaimTime, ownerId == null ? null : LocalDateTime.now())
                    .set(CrmCustomer::getUpdateTime, LocalDateTime.now())
                    .eq(CrmCustomer::getId, x.getId()));
        }
    }

    /**
     * 领取公海客户
     *
     * @return 领取成功的数量（已被他人领取的跳过）
     */
    @Transactional
    public int claim(List<Long> customerIds) {
        LoginUser user = SecurityUtils.getLoginUser();
        int count = 0;
        for (Long id : customerIds) {
            detail(id);
            ensure(id);
            count += customerMapper.claim(id, user.userId(), user.deptId());
        }
        return count;
    }

    /** 放回公海：负责人本人或有分配权限 */
    @Transactional
    public void release(List<Long> customerIds) {
        for (Long id : customerIds) {
            checkOwnerOrPerm(detail(id), "crm:customer:assign");
        }
        assign(customerIds, null);
    }

    // ---------------------------------------------------------------- 联系人

    public List<CrmContact> contacts(Long customerId) {
        return contactMapper.selectList(Wrappers.<CrmContact>lambdaQuery()
                .eq(CrmContact::getCustomerId, customerId)
                .orderByDesc(CrmContact::getIsPrimary).orderByAsc(CrmContact::getId));
    }

    /**
     * 新增 / 修改联系人。首要联系人即客户资料的联系人、联系电话：设为首要或修改首要联系人时写回客户主数据；
     * 首要联系人不能直接取消，把其他联系人设为首要即可更换；客户的第一个联系人自动为首要
     */
    @Transactional
    public void saveContact(Long id, CrmContact contact) {
        CrmCustomer c = detail(contact.getCustomerId());
        checkOwnerOrPerm(c, "crm:customer:edit");
        boolean primary = Integer.valueOf(1).equals(contact.getIsPrimary())
                || !contactMapper.exists(Wrappers.<CrmContact>lambdaQuery().eq(CrmContact::getCustomerId, contact.getCustomerId()));
        if (id == null) {
            contact.setIsPrimary(primary ? 1 : 0);
            contact.setId(null);
            contactMapper.insert(contact);
        } else {
            CrmContact old = contactMapper.selectById(id);
            if (old == null || !Objects.equals(old.getCustomerId(), contact.getCustomerId())) {
                throw new BizException("crm.error.contactDoesNotExist");
            }
            primary = primary || Integer.valueOf(1).equals(old.getIsPrimary());
            contact.setIsPrimary(primary ? 1 : 0);
            contact.setId(id);
            contactMapper.updateById(contact);
        }
        if (primary) {
            contactMapper.update(Wrappers.<CrmContact>lambdaUpdate().set(CrmContact::getIsPrimary, 0)
                    .eq(CrmContact::getCustomerId, contact.getCustomerId()).ne(CrmContact::getId, contact.getId()));
            CrmContact saved = contactMapper.selectById(contact.getId());
            scmCustomerService.syncPrimaryContact(saved.getCustomerId(), saved.getName(), saved.getPhone());
        }
    }

    /** 删除联系人：删除的是首要联系人时，最早添加的其他联系人成为首要并写回客户资料，没有其他联系人时清空客户资料的联系人 */
    @Transactional
    public void deleteContact(Long id) {
        CrmContact contact = contactMapper.selectById(id);
        if (contact == null) {
            return;
        }
        checkOwnerOrPerm(detail(contact.getCustomerId()), "crm:customer:edit");
        contactMapper.deleteById(id);
        if (Integer.valueOf(1).equals(contact.getIsPrimary())) {
            CrmContact next = contacts(contact.getCustomerId()).stream().findFirst().orElse(null);
            if (next != null) {
                contactMapper.update(Wrappers.<CrmContact>lambdaUpdate().set(CrmContact::getIsPrimary, 1).eq(CrmContact::getId, next.getId()));
            }
            scmCustomerService.syncPrimaryContact(contact.getCustomerId(), next == null ? null : next.getName(), next == null ? null : next.getPhone());
        }
    }

    /**
     * 客户资料（往来单位、CRM 客户表单、导入等）的联系人变化时同步首要联系人：已有同名联系人的设为首要并更新电话，
     * 否则新建首要联系人，原首要联系人保留为普通联系人；联系人清空时只取消首要标记，联系人保留
     */
    @EventListener
    public void onCustomerContactChanged(CustomerContactChangedEvent e) {
        String name = StringUtils.hasText(e.contact()) ? e.contact().trim() : null;
        Long primaryId = null;
        if (name != null) {
            CrmContact same = contacts(e.customerId()).stream().filter(ct -> name.equals(ct.getName())).findFirst().orElse(null);
            String phone = StringUtils.hasText(e.phone()) ? e.phone().trim() : null;
            if (same == null) {
                CrmContact ct = new CrmContact();
                ct.setCustomerId(e.customerId());
                ct.setName(name);
                ct.setPhone(phone);
                ct.setIsPrimary(1);
                contactMapper.insert(ct);
                primaryId = ct.getId();
            } else {
                contactMapper.update(Wrappers.<CrmContact>lambdaUpdate().set(CrmContact::getIsPrimary, 1).set(CrmContact::getPhone, phone)
                        .eq(CrmContact::getId, same.getId()));
                primaryId = same.getId();
            }
        }
        contactMapper.update(Wrappers.<CrmContact>lambdaUpdate().set(CrmContact::getIsPrimary, 0)
                .eq(CrmContact::getCustomerId, e.customerId()).eq(CrmContact::getIsPrimary, 1)
                .ne(primaryId != null, CrmContact::getId, primaryId));
    }

    // ---------------------------------------------------------------- 供其他服务使用

    /** 客户的经营信息，没有时新建（在公海） */
    CrmCustomer ensure(Long customerId) {
        CrmCustomer x = customerMapper.selectOne(Wrappers.<CrmCustomer>lambdaQuery().eq(CrmCustomer::getCustomerId, customerId));
        if (x != null) {
            return x;
        }
        x = new CrmCustomer();
        x.setCustomerId(customerId);
        x.setStage(CustomerStage.POTENTIAL);
        try {
            concurrentInsert.execute(x, customerMapper::insert);
        } catch (DuplicateKeyException e) {
            return customerMapper.selectOne(Wrappers.<CrmCustomer>lambdaQuery().eq(CrmCustomer::getCustomerId, customerId));
        }
        return x;
    }

    /**
     * 新建线索转化来的客户：线索的联系人作为客户资料的联系人（由 {@link #onCustomerContactChanged} 建立首要联系人），
     * 再补充线索中的职务、邮箱
     */
    @Transactional
    public Long createFromLead(ScmCustomer sc, CrmCustomer ext, String title, String email) {
        scmCustomerService.create(sc);
        ext.setCustomerId(sc.getId());
        customerMapper.insert(ext);
        if (StringUtils.hasText(sc.getContact()) && (StringUtils.hasText(title) || StringUtils.hasText(email))) {
            contactMapper.update(Wrappers.<CrmContact>lambdaUpdate().set(CrmContact::getTitle, title).set(CrmContact::getEmail, email)
                    .eq(CrmContact::getCustomerId, sc.getId()).eq(CrmContact::getIsPrimary, 1));
        }
        return sc.getId();
    }

    /** 写跟进后更新最近 / 下次跟进时间 */
    void touchFollow(Long customerId, LocalDateTime followTime, LocalDateTime nextTime) {
        CrmCustomer x = ensure(customerId);
        customerMapper.update(Wrappers.<CrmCustomer>lambdaUpdate()
                .set(CrmCustomer::getLastFollowTime, followTime)
                .set(CrmCustomer::getNextFollowTime, nextTime)
                .eq(CrmCustomer::getId, x.getId())
                .and(w -> w.isNull(CrmCustomer::getLastFollowTime).or().le(CrmCustomer::getLastFollowTime, followTime)));
    }

    /** 赢单：客户阶段变为成交 */
    void markDeal(Long customerId) {
        CrmCustomer x = ensure(customerId);
        customerMapper.update(Wrappers.<CrmCustomer>lambdaUpdate().set(CrmCustomer::getStage, CustomerStage.DEAL).eq(CrmCustomer::getId, x.getId()));
    }

    void checkOwnerOrPerm(CrmCustomer c, String perm) {
        if (!Objects.equals(c.getOwnerId(), SecurityUtils.getUserId()) && !permissionService.hasPerm(perm)) {
            throw new BizException("crm.error.onlyOwnerOperateCustomer");
        }
    }

    /** 表单中的基本信息填入客户主数据（为空即清空） */
    private static void fillScm(ScmCustomer sc, CrmCustomerRequest req) {
        sc.setCode(req.code());
        sc.setName(req.name().trim());
        sc.setLevel(trimToNull(req.level()));
        sc.setContact(trimToNull(req.contact()));
        sc.setPhone(trimToNull(req.phone()));
        sc.setAddress(trimToNull(req.address()));
        sc.setTaxNo(trimToNull(req.taxNo()));
        sc.setRegion(req.region());
        sc.setWebsite(trimToNull(req.website()));
    }

    private static String trimToNull(String s) {
        return StringUtils.hasText(s) ? s.trim() : null;
    }

    private static CrmCustomer newExt(Long customerId, CrmCustomerRequest req) {
        CrmCustomer x = new CrmCustomer();
        x.setCustomerId(customerId);
        x.setIndustry(req.industry());
        x.setSource(req.source());
        x.setStage(req.stage() == null ? CustomerStage.POTENTIAL : req.stage());
        return x;
    }
}
