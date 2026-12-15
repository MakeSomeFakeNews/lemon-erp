package com.lemon.erp.modules.hr.service;

import com.lemon.erp.framework.job.JobHandler;
import com.lemon.erp.framework.job.JobParams;
import com.lemon.erp.framework.message.MessageCategory;
import com.lemon.erp.framework.message.MessageSender;
import com.lemon.erp.framework.message.MessageSender.Message;
import com.lemon.erp.modules.hr.entity.HrEmployee;
import com.lemon.erp.modules.hr.entity.HrEmployeeChange;
import com.lemon.erp.modules.hr.model.ChangeType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 人事异动生效：预约的转正、调岗、离职到生效日期后生效（修改员工状态、部门职位，离职停用账号并交接），
 * 通知办理人和员工本人（离职只通知办理人）。
 * 每小时执行，处理所有生效日期已到的待生效异动，服务停机或某次没有执行时下次补上；
 * 每条一个事务，一条失败不影响其他，下次执行重试；已生效的不会重复处理
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class HrChangeApplyJob implements JobHandler {

    private final HrEmployeeService employeeService;
    private final MessageSender messageSender;
    private final TransactionTemplate transactionTemplate;

    @Override
    public String key() {
        return "hr.changeApply";
    }

    @Override
    public String name() {
        return "hr.label.applyScheduledChanges";
    }

    @Override
    public String defaultCron() {
        return "0 2 * * * *";
    }

    @Override
    public String run(JobParams params) {
        LocalDate today = LocalDate.now();
        int applied = 0;
        List<String> failures = new ArrayList<>();
        for (Long id : employeeService.duePendingIds(today)) {
            try {
                Boolean done = transactionTemplate.execute(status -> {
                    HrEmployeeChange c = employeeService.applyDue(id, today);
                    if (c == null) {
                        return false;
                    }
                    notify(c);
                    return true;
                });
                if (Boolean.TRUE.equals(done)) {
                    applied++;
                }
            } catch (RuntimeException e) {
                log.warn("人事异动 {} 到期生效失败", id, e);
                failures.add(id + " " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
            }
        }
        return "生效 " + applied + " 条" + (failures.isEmpty() ? "" : "，失败 " + failures.size() + " 条（" + String.join("；", failures) + "）");  // i18n-ignore 任务日志存库
    }

    private void notify(HrEmployeeChange c) {
        HrEmployee e = employeeService.get(c.getEmployeeId());
        String action = switch (c.getType()) {
            case REGULAR -> "转正";  // i18n-ignore 站内消息存库
            case TRANSFER -> "调岗";  // i18n-ignore 站内消息存库
            default -> "离职";  // i18n-ignore 站内消息存库
        };
        Message m = Message.of(MessageCategory.REMIND, "员工「" + e.getName() + "」" + action + "已生效",  // i18n-ignore 站内消息存库
                "工号 " + e.getEmpNo() + "，预约的" + action + "已于 " + c.getChangeDate() + " 按生效日期自动办理", "/hr/employee")  // i18n-ignore 站内消息存库
                .dedup("hr-change:" + c.getId());
        List<Long> to = new ArrayList<>();
        to.add(c.getCreateBy());
        if (c.getType() != ChangeType.LEAVE) {
            to.add(e.getUserId());
        }
        messageSender.send(to, m);
    }
}
