package com.lemon.erp.modules.hr.service;

import com.lemon.erp.modules.hr.model.HolidayType;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.i18n.Messages;
import com.lemon.erp.modules.hr.entity.HrEmployee;
import com.lemon.erp.modules.hr.entity.HrHoliday;
import com.lemon.erp.modules.hr.entity.HrShift;
import com.lemon.erp.modules.hr.mapper.HrEmployeeMapper;
import com.lemon.erp.modules.hr.mapper.HrHolidayMapper;
import com.lemon.erp.modules.hr.mapper.HrShiftMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 工作日历与班次：工作日 = 周一至周五 + 调休上班 - 法定节假日；员工未指定班次时使用默认班次
 */
@Service
@RequiredArgsConstructor
public class HrCalendarService {

    /** 日期类型，决定加班费倍数 */
    public enum DayType { WORKDAY, RESTDAY, HOLIDAY }

    private final HrShiftMapper shiftMapper;
    private final HrHolidayMapper holidayMapper;
    private final HrPayrollLock payrollLock;
    private final ApplicationEventPublisher events;
    private final HrEmployeeMapper employeeMapper;

    // ---------------------------------------------------------------- 班次

    public List<HrShift> shifts() {
        return shiftMapper.selectList(Wrappers.<HrShift>lambdaQuery().orderByDesc(HrShift::getIsDefault).orderByAsc(HrShift::getId));
    }

    @Transactional
    public void saveShift(Long id, HrShift shift) {
        if (!shift.getEndTime().isAfter(shift.getStartTime())) {
            throw new BizException("hr.error.endTimeMustLaterStartTime");
        }
        if (shift.getFlexMinutes() == null) shift.setFlexMinutes(0);
        if (shift.getWorkHours() == null) shift.setWorkHours(BigDecimal.valueOf(8));
        boolean makeDefault = Integer.valueOf(1).equals(shift.getIsDefault()) || !shiftMapper.exists(Wrappers.emptyWrapper());
        shift.setIsDefault(makeDefault ? 1 : 0);
        if (id == null) {
            shift.setId(null);
            shiftMapper.insert(shift);
        } else {
            HrShift old = shiftMapper.selectById(id);
            if (old == null) {
                throw new BizException("hr.error.shiftDoesNotExist");
            }
            if (Integer.valueOf(1).equals(old.getIsDefault())) {
                shift.setIsDefault(1);
            }
            shift.setId(id);
            shiftMapper.updateById(shift);
        }
        if (makeDefault) {
            shiftMapper.update(Wrappers.<HrShift>lambdaUpdate().set(HrShift::getIsDefault, 0).ne(HrShift::getId, shift.getId()));
        }
    }

    public void deleteShift(Long id) {
        HrShift shift = shiftMapper.selectById(id);
        if (shift == null) {
            return;
        }
        if (Integer.valueOf(1).equals(shift.getIsDefault())) {
            throw new BizException("hr.error.defaultShiftCannotDeletedSetAnother");
        }
        if (employeeMapper.exists(Wrappers.<HrEmployee>lambdaQuery().eq(HrEmployee::getShiftId, id))) {
            throw new BizException("hr.error.shiftAssignedEmployeesCannotDeleted", shift.getName());
        }
        shiftMapper.deleteById(id);
    }

    /** 默认班次；没有配置时按 9:00-18:00 */
    public HrShift defaultShift() {
        HrShift shift = shiftMapper.selectList(Wrappers.<HrShift>lambdaQuery().eq(HrShift::getIsDefault, 1)).stream().findFirst().orElse(null);
        if (shift == null) {
            shift = new HrShift();
            shift.setName(Messages.get("hr.text.standardShift"));
            shift.setStartTime(LocalTime.of(9, 0));
            shift.setEndTime(LocalTime.of(18, 0));
            shift.setFlexMinutes(0);
            shift.setWorkHours(BigDecimal.valueOf(8));
        }
        return shift;
    }

    /** 员工的班次 */
    public HrShift shiftOf(HrEmployee e) {
        HrShift shift = e.getShiftId() == null ? null : shiftMapper.selectById(e.getShiftId());
        return shift != null ? shift : defaultShift();
    }

    /** 全部班次 ID → 班次，批量计算时使用 */
    Map<Long, HrShift> shiftMap() {
        return shifts().stream().collect(Collectors.toMap(HrShift::getId, Function.identity()));
    }

    // ---------------------------------------------------------------- 节假日

    public List<HrHoliday> holidays(int year) {
        return holidayMapper.selectList(Wrappers.<HrHoliday>lambdaQuery()
                .between(HrHoliday::getHolidayDate, LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31))
                .orderByAsc(HrHoliday::getHolidayDate));
    }

    /** 仅通知实际改变工作日类型的日期，供同事务内重算已有考勤 */
    record CalendarChanged(Set<LocalDate> dates) {
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void saveHoliday(Long id, HrHoliday holiday) {
        HrHoliday old = id == null ? null : holidayMapper.selectById(id);
        if (id != null && old == null) {
            throw new BizException("hr.error.calendarChanged");
        }
        Set<LocalDate> dates = new TreeSet<>();
        dates.add(holiday.getHolidayDate());
        if (old != null) {
            dates.add(old.getHolidayDate());
        }
        boolean changed = old == null || dates.size() > 1 || old.getType() != holiday.getType();
        payrollLock.checkCalendar(dates, changed);
        HrHoliday exist = holidayMapper.selectOne(Wrappers.<HrHoliday>lambdaQuery().eq(HrHoliday::getHolidayDate, holiday.getHolidayDate()));
        if (exist != null && !Objects.equals(exist.getId(), id)) {
            throw new BizException("hr.error.alreadySet", holiday.getHolidayDate(), exist.getName());
        }
        holiday.setId(id);
        if (old == null) {
            holidayMapper.insert(holiday);
        } else if (holidayMapper.update(holiday, Wrappers.<HrHoliday>lambdaUpdate()
                .eq(HrHoliday::getId, id).eq(HrHoliday::getHolidayDate, old.getHolidayDate()).eq(HrHoliday::getType, old.getType())) != 1) {
            // 等待月份锁期间记录可能被移到未锁定的月份，不能按旧日期继续修改。
            throw new BizException("hr.error.calendarChanged");
        }
        if (changed) {
            events.publishEvent(new CalendarChanged(dates));
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deleteHoliday(List<Long> ids) {
        List<HrHoliday> holidays = holidayMapper.selectList(Wrappers.<HrHoliday>lambdaQuery().in(HrHoliday::getId, ids).orderByAsc(HrHoliday::getId));
        if (holidays.size() != ids.stream().distinct().count()) {
            throw new BizException("hr.error.calendarChanged");
        }
        Set<LocalDate> dates = holidays.stream().map(HrHoliday::getHolidayDate).collect(Collectors.toCollection(TreeSet::new));
        payrollLock.checkCalendar(dates, true);
        for (HrHoliday old : holidays) {
            if (holidayMapper.delete(Wrappers.<HrHoliday>lambdaQuery().eq(HrHoliday::getId, old.getId())
                    .eq(HrHoliday::getHolidayDate, old.getHolidayDate()).eq(HrHoliday::getType, old.getType())) != 1) {
                throw new BizException("hr.error.calendarChanged");
            }
        }
        events.publishEvent(new CalendarChanged(dates));
    }

    /** 区间内设置过的节假日 / 调休上班日 */
    public Map<LocalDate, HrHoliday> holidayMap(LocalDate from, LocalDate to) {
        return holidayMapper.selectList(Wrappers.<HrHoliday>lambdaQuery().between(HrHoliday::getHolidayDate, from, to))
                .stream().collect(Collectors.toMap(HrHoliday::getHolidayDate, Function.identity()));
    }

    public static boolean isWorkday(LocalDate date, Map<LocalDate, HrHoliday> holidays) {
        HrHoliday h = holidays.get(date);
        if (h != null) {
            return h.getType() == HolidayType.WORKDAY;
        }
        return date.getDayOfWeek() != DayOfWeek.SATURDAY && date.getDayOfWeek() != DayOfWeek.SUNDAY;
    }

    public static DayType dayType(LocalDate date, Map<LocalDate, HrHoliday> holidays) {
        HrHoliday h = holidays.get(date);
        if (h != null && h.getType() == HolidayType.HOLIDAY) {
            return DayType.HOLIDAY;
        }
        return isWorkday(date, holidays) ? DayType.WORKDAY : DayType.RESTDAY;
    }

    /** [from, to] 内的工作日；from 晚于 to 时为空 */
    public static List<LocalDate> workdays(LocalDate from, LocalDate to, Map<LocalDate, HrHoliday> holidays) {
        List<LocalDate> days = new ArrayList<>();
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            if (isWorkday(d, holidays)) {
                days.add(d);
            }
        }
        return days;
    }

    public boolean isWorkday(LocalDate date) {
        return isWorkday(date, holidayMap(date, date));
    }
}
