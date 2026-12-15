package com.lemon.erp.modules.scm.event;

/**
 * 客户资料的联系人或联系电话变化（新增客户时填写了联系人也会发布；与保存同一事务）：
 * 客户关系模块据此同步首要联系人，使「往来单位」的联系人与 CRM 的首要联系人始终是同一个人。
 * 由 CRM 联系人发起的同步（{@code ScmCustomerService.syncPrimaryContact}）不发布本事件
 *
 * @param contact 新的联系人，为空表示已清空
 * @param phone   新的联系电话
 */
public record CustomerContactChangedEvent(Long customerId, String contact, String phone) {
}
