package com.lemon.erp.modules.scm.model;

import com.lemon.erp.framework.security.datascope.DataPermissionRule;

import java.util.function.BiFunction;
import java.util.function.LongFunction;

/**
 * 可以追加备注、登记待处理事项的业务记录（单据或客户），由 {@code DocNoteTargetProvider} 登记。
 * 备注只读写 scm_doc_note，不修改单据本身，任何状态（含已审核、已完成、已关闭）都可以追加
 *
 * @param code     业务类型，前端 DocNotePanel 的 biz-type，存入 scm_doc_note.biz_type
 * @param labelKey 名称的消息键
 * @param viewPerm 查看该记录需要的权限（多个用逗号分隔，有其一即可）；查看备注与查看记录相同，追加备注另需 scm:docNote:add
 * @param rule     记录的数据权限规则，为空不按数据权限过滤
 * @param loader   按 ID 读取记录（在数据权限规则下执行），返回 null 表示不存在或无权访问
 * @param lines    明细行 → 物料：参数为记录 ID、明细行 ID，明细行不属于该记录时返回 null；没有明细的记录为 null
 */
public record DocNoteTarget(String code, String labelKey, String viewPerm, DataPermissionRule rule,
                            LongFunction<Subject> loader, BiFunction<Long, Long, Long> lines) {

    /**
     * 备注关联的单据信息（写入备注的快照，用于客户资料、往来对账单、待处理事项列表的查询和数据权限）
     *
     * @param docNo      单据号（客户为客户编码）
     * @param customerId 客户（销售类单据）
     * @param supplierId 供应商（采购类单据）
     * @param orderId    关联的订单（订单本身、出入库单 / 发货通知的来源订单、已转订单的报价），用于暂缓发货和对账单的关联
     * @param deptId     单据的制单部门（备注按单据的数据权限查看），为空时取登记人的部门
     * @param userId     单据的制单人，为空时取登记人
     */
    public record Subject(String docNo, Long customerId, Long supplierId, Long orderId, Long deptId, Long userId) {
    }
}
