package com.lemon.erp.modules.mes.service;

import com.lemon.erp.framework.job.JobHandler;
import com.lemon.erp.framework.job.JobParams;
import com.lemon.erp.framework.message.MessageCategory;
import com.lemon.erp.framework.message.MessageSender;
import com.lemon.erp.framework.message.MessageSender.Message;
import com.lemon.erp.modules.mes.dto.EquipmentCheckViews;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 设备点检提醒：当天需要点检、还没有点检的设备，合并为一条消息提醒点检人员（mes:eqCheck:add），每天一次
 */
@Component
@RequiredArgsConstructor
public class MesEquipmentCheckRemindJob implements JobHandler {

    private final MesEquipmentCheckService checkService;
    private final MessageSender messageSender;

    @Override
    public String key() {
        return "mes.equipmentCheckRemind";
    }

    @Override
    public String name() {
        return "mes.label.equipmentCheckReminder";
    }

    @Override
    public String defaultCron() {
        return "0 0 10 * * *";
    }

    @Override
    public String run(JobParams params) {
        List<EquipmentCheckViews.Today> rows = checkService.unchecked();
        if (!rows.isEmpty()) {
            String names = rows.stream().limit(5).map(r -> r.getCode() + " " + r.getName()).collect(Collectors.joining("、"));
            messageSender.sendToPermission("mes:eqCheck:add", Message.of(MessageCategory.REMIND, "今天还有 " + rows.size() + " 台设备没有点检", // i18n-ignore
                    names + (rows.size() > 5 ? " 等" : ""), "/mes/equipment-check").dedup("equipment-check:" + LocalDate.now())); // i18n-ignore
        }
        return "未点检 " + rows.size() + " 台设备"; // i18n-ignore
    }
}
