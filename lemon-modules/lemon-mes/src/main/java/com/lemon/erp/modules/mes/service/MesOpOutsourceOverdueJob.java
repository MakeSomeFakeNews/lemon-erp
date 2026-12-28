package com.lemon.erp.modules.mes.service;

import com.lemon.erp.framework.job.JobHandler;
import com.lemon.erp.framework.job.JobParams;
import com.lemon.erp.framework.message.MessageCategory;
import com.lemon.erp.framework.message.MessageSender;
import com.lemon.erp.framework.message.MessageSender.Message;
import com.lemon.erp.modules.mes.mapper.MesJobMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 工序委外逾期提醒：已过要求收回日期、加工商处还有在制品的委外单，提醒制单人（每张单每天一次）
 */
@Component
@RequiredArgsConstructor
public class MesOpOutsourceOverdueJob implements JobHandler {

    private final MesJobMapper jobMapper;
    private final MessageSender messageSender;

    @Override
    public String key() {
        return "mes.opOutsourceOverdue";
    }

    @Override
    public String name() {
        return "mes.label.opOutsourceOverdueReminder";
    }

    @Override
    public String defaultCron() {
        return "0 45 8 * * *";
    }

    @Override
    public String run(JobParams params) {
        LocalDate today = LocalDate.now();
        List<Map<String, Object>> rows = jobMapper.selectOverdueOpOutsources(today);
        for (Map<String, Object> r : rows) {
            if (r.get("createBy") == null) {
                continue;
            }
            messageSender.send(List.of(((Number) r.get("createBy")).longValue()), Message.of(MessageCategory.ALERT,
                    "工序委外 " + r.get("orderNo") + " 已逾期", r.get("supplierName") + " 要求 " + r.get("dueDate") + " 收回，请跟进", // i18n-ignore
                    "/mes/op-outsource").dedup("op-outsource-overdue:" + r.get("id") + ":" + today));
        }
        return "提醒 " + rows.size() + " 张工序委外单"; // i18n-ignore
    }
}
