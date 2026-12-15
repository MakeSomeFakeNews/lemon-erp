package com.lemon.erp.framework.workflow;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.util.Arrays;
import java.util.List;

/**
 * 业务单据接入的流程：业务模块把它声明为 Spring Bean，说明发起流程时传入哪些流程变量。
 * 流程设计器据此在条件分支中提供可选的变量；这些流程只能由业务单据发起，「发起申请」中不显示。
 *
 * @param processKey 流程标识，与流程模型的标识一致
 * @param name       业务名称（消息键），如「采购订单审核」；变量的 label 同样是消息键，输出时 {@code Messages.get}
 * @param variables  发起时传入、可用于条件分支的流程变量
 * @param recordType 单据登记的业务记录类型（{@code framework/record/RecordType} 的 code），流程详情中展示该单据的附件，
 *                   参与审批的人（发起人、审批人、抄送人）没有单据的查看权限也可以查看、下载附件；为空不展示
 * @param keyPrefix  业务标识前缀（与 {@link ApprovalFlow#keyPrefix()} 一致），业务标识去掉前缀即单据 ID
 */
public record FlowBusiness(String processKey, String name, List<Variable> variables,
                           String recordType, @JsonIgnore String keyPrefix) {

    public FlowBusiness(String processKey, String name, List<Variable> variables) {
        this(processKey, name, variables, null, null);
    }

    public static FlowBusiness of(String processKey, String name, Variable... variables) {
        return new FlowBusiness(processKey, name, List.of(variables));
    }

    /**
     * 流程详情中展示单据的附件（如报销单的票据照片），审批人据此核对
     *
     * @param recordType 单据的业务记录类型 code
     * @param flow       单据接入审批的声明（取业务标识前缀）
     */
    public FlowBusiness withRecord(String recordType, ApprovalFlow flow) {
        return new FlowBusiness(processKey, name, variables, recordType, flow.keyPrefix());
    }

    /** 业务标识对应的单据 ID；没有登记单据类型或业务标识不是本流程的格式时返回 null */
    public Long recordId(String businessKey) {
        if (recordType == null || businessKey == null || !businessKey.startsWith(keyPrefix)) {
            return null;
        }
        try {
            return Long.valueOf(businessKey.substring(keyPrefix.length()));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 流程变量的类型，与流程表单字段类型（FieldType）中的同名取值一致 */
    public enum VariableType {
        /** 数字 */
        NUMBER,
        /** 文本 */
        INPUT,
        /** 下拉选择 */
        SELECT
    }

    /**
     * 流程变量
     *
     * @param type     变量类型，与流程表单字段类型一致
     * @param dictType SELECT 类型的取值来自哪个字典（可选值为字典值）
     * @param options  SELECT 类型不使用字典时的可选值；使用字典时为字典之外额外的可选值（如加班时假期类型为 OVERTIME）
     */
    public record Variable(String field, String label, VariableType type, String dictType, List<String> options) {

        public static Variable number(String field, String label) {
            return new Variable(field, label, VariableType.NUMBER, null, List.of());
        }

        public static Variable text(String field, String label) {
            return new Variable(field, label, VariableType.INPUT, null, List.of());
        }

        /** 取值来自字典，另外还可能取字典之外的几个固定值 */
        public static Variable dict(String field, String label, String dictType, String... extraOptions) {
            return new Variable(field, label, VariableType.SELECT, dictType, List.of(extraOptions));
        }

        public static Variable select(String field, String label, String... options) {
            return new Variable(field, label, VariableType.SELECT, null, List.of(options));
        }

        /** 可选值为枚举的名称 */
        public static Variable select(String field, String label, Enum<?>... options) {
            return new Variable(field, label, VariableType.SELECT, null, Arrays.stream(options).map(Enum::name).toList());
        }
    }
}
