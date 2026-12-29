package com.lemon.erp.modules.hr.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.i18n.Messages;
import com.lemon.erp.framework.data.ConcurrentInsert;
import com.lemon.erp.modules.hr.entity.HrPayroll;
import com.lemon.erp.modules.hr.entity.HrPayrollMonth;
import com.lemon.erp.modules.hr.mapper.HrPayrollMapper;
import com.lemon.erp.modules.hr.mapper.HrPayrollMonthMapper;
import com.lemon.erp.modules.hr.model.PayrollStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.Collection;

/**
 * 工资表和考勤共用月份锁，按月份从早到晚锁定。确认先取得锁时禁止改考勤；
 * 考勤先变更时工资草稿失效，避免审批和工资确认各自使用旧数据同时成功。
 */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class HrPayrollLock {

    private final HrPayrollMonthMapper monthMapper;
    private final HrPayrollMapper payrollMapper;
    private final ConcurrentInsert concurrentInsert;

    /** 先锁月份，再读取该月当前的工资表状态。不存在工资表也有互斥行 */
    HrPayrollMonth lock(int period) {
        if (!monthMapper.exists(Wrappers.<HrPayrollMonth>lambdaQuery().eq(HrPayrollMonth::getPeriod, period))) {
            HrPayrollMonth month = new HrPayrollMonth();
            month.setPeriod(period);
            month.setAttendanceChanged(0);
            try {
                concurrentInsert.execute(month, monthMapper::insert);
            } catch (DuplicateKeyException ignored) {
                // 另一事务已创建，下面锁定读最新记录。
            }
        }
        return monthMapper.selectForUpdate(period);
    }

    /** 打卡、补录、删除考勤 */
    void attendanceChanged(LocalDate date, String what) {
        check(YearMonth.from(date), what, true);
    }

    /** 节假日可能跨月迁移或批量删除。按月份升序只锁定实际涉及的月份 */
    void checkCalendar(Collection<LocalDate> dates, boolean changed) {
        dates.stream().map(YearMonth::from).distinct().sorted().forEach(ym -> check(ym, "hr.label.changeCalendar", changed));
    }

    /** 请假可能跨月影响出勤；恰好止于次月零点时不包含次月 */
    void checkOpen(LocalDateTime start, LocalDateTime end, String what, boolean changesAttendance) {
        YearMonth last = YearMonth.from(end.minusNanos(1));
        for (YearMonth ym = YearMonth.from(start); !ym.isAfter(last); ym = ym.plusMonths(1)) {
            check(ym, what, changesAttendance);
        }
    }

    private void check(YearMonth ym, String what, boolean changesAttendance) {
        int period = ym.getYear() * 100 + ym.getMonthValue();
        HrPayrollMonth month = lock(period);
        HrPayroll payroll = payrollMapper.selectForUpdate(period);
        if (payroll == null) {
            return;
        }
        if (payroll.getStatus() != PayrollStatus.DRAFT) {
            throw new BizException("hr.error.payrollHasConfirmedCannot", ym.getYear(), ym.getMonthValue(), Messages.get(what));
        }
        if (changesAttendance) {
            setChanged(month, 1);
        }
    }

    void generated(HrPayrollMonth month) {
        setChanged(month, 0);
    }

    private void setChanged(HrPayrollMonth month, int changed) {
        if (month.getAttendanceChanged() != changed) {
            monthMapper.update(Wrappers.<HrPayrollMonth>lambdaUpdate().set(HrPayrollMonth::getAttendanceChanged, changed)
                    .eq(HrPayrollMonth::getId, month.getId()));
        }
    }
}
