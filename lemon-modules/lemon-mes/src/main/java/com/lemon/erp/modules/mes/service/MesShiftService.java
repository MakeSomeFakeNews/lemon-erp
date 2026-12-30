package com.lemon.erp.modules.mes.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.modules.mes.dto.ShiftRequest;
import com.lemon.erp.modules.mes.dto.ShiftView;
import com.lemon.erp.modules.mes.entity.MesDispatch;
import com.lemon.erp.modules.mes.entity.MesReport;
import com.lemon.erp.modules.mes.entity.MesShift;
import com.lemon.erp.modules.mes.entity.MesWorkCenter;
import com.lemon.erp.modules.mes.mapper.MesDispatchMapper;
import com.lemon.erp.modules.mes.mapper.MesReportMapper;
import com.lemon.erp.modules.mes.mapper.MesShiftMapper;
import com.lemon.erp.modules.mes.mapper.MesWorkCenterMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 生产班次：工作中心勾选班次后，每日工时 = 各班次工时之和（保存在工作中心上，排程、负荷、OEE、看板照常使用），
 * 派工、报工可以按班次；没有勾选班次的工作中心不分班次。
 * <p>
 * 报工日期按班次开始的日期：夜班过了零点报工仍算前一天
 */
@Service
@RequiredArgsConstructor
public class MesShiftService {

    /** 换班后的这段时间内报工，默认算上一班：刚交班的人在补报 */
    private static final Duration HANDOVER = Duration.ofMinutes(30);
    private static final BigDecimal DAY_HOURS = BigDecimal.valueOf(24);

    private final MesShiftMapper shiftMapper;
    private final MesWorkCenterMapper workCenterMapper;
    private final MesReportMapper reportMapper;
    private final MesDispatchMapper dispatchMapper;

    public List<MesShift> list() {
        return shiftMapper.selectList(Wrappers.<MesShift>lambdaQuery().orderByAsc(MesShift::getSort).orderByAsc(MesShift::getId));
    }

    /** 整体保存；工时有变化时重新计算使用它的工作中心的每日工时，已被使用的班次不能删除 */
    @Transactional
    public void save(ShiftRequest req) {
        if (req.items().stream().map(i -> i.name().trim()).distinct().count() < req.items().size()) {
            throw new BizException("mes.error.shiftNameDuplicated");
        }
        Map<Long, MesShift> old = list().stream().collect(Collectors.toMap(MesShift::getId, Function.identity()));
        Set<Long> kept = req.items().stream().map(ShiftRequest.Item::id).filter(Objects::nonNull).collect(Collectors.toSet());
        for (MesShift s : old.values()) {
            if (!kept.contains(s.getId())) {
                checkUnused(s);
                shiftMapper.deleteById(s.getId());
            }
        }
        int sort = 0;
        for (ShiftRequest.Item i : req.items()) {
            long minutes = Duration.between(i.startTime(), i.endTime()).toMinutes();
            BigDecimal span = BigDecimal.valueOf(minutes <= 0 ? minutes + 1440 : minutes);
            if (i.hours().multiply(BigDecimal.valueOf(60)).compareTo(span) > 0) {
                throw new BizException("mes.error.shiftHoursExceedSpan", i.name());
            }
            MesShift s = new MesShift();
            s.setName(i.name().trim());
            s.setStartTime(i.startTime());
            s.setEndTime(i.endTime());
            s.setHours(i.hours());
            s.setSort(++sort);
            if (i.id() == null) {
                shiftMapper.insert(s);
            } else if (old.containsKey(i.id())) {
                s.setId(i.id());
                shiftMapper.updateById(s);
            } else {
                throw new BizException("mes.error.shiftDoesNotExist");
            }
        }
        for (MesWorkCenter wc : workCenterMapper.selectList(Wrappers.<MesWorkCenter>lambdaQuery().isNotNull(MesWorkCenter::getShiftIds))) {
            BigDecimal hours = dailyHours(wc.getShiftIds());
            if (hours.compareTo(wc.getDailyHours()) != 0) {
                workCenterMapper.update(Wrappers.<MesWorkCenter>lambdaUpdate().set(MesWorkCenter::getDailyHours, hours).eq(MesWorkCenter::getId, wc.getId()));
            }
        }
    }

    /** 各班次工时之和，超过 24 小时或班次不存在时报错 */
    BigDecimal dailyHours(String shiftIds) {
        List<Long> ids = parse(shiftIds);
        List<MesShift> shifts = shiftMapper.selectByIds(ids);
        if (shifts.size() < new HashSet<>(ids).size()) {
            throw new BizException("mes.error.shiftDoesNotExist");
        }
        BigDecimal total = shifts.stream().map(MesShift::getHours).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (total.compareTo(DAY_HOURS) > 0) {
            throw new BizException("mes.error.shiftHoursExceedDay", total.stripTrailingZeros().toPlainString());
        }
        return total;
    }

    /**
     * 报工时工作中心的班次和默认值
     *
     * @param shiftId 已确定的班次（派工指定），为空时按当前时间：最近一个已开始超过 30 分钟的班次
     */
    public ShiftView current(Long workCenterId, Long shiftId, LocalDateTime now) {
        MesWorkCenter wc = workCenterId == null ? null : workCenterMapper.selectById(workCenterId);
        Set<Long> ids = wc == null ? Set.of() : new HashSet<>(parse(wc.getShiftIds()));
        List<MesShift> shifts = list().stream().filter(s -> ids.contains(s.getId())).toList();
        MesShift given = shifts.stream().filter(s -> s.getId().equals(shiftId)).findFirst().orElse(null);
        if (given != null) {
            return new ShiftView(shifts, given.getId(), startOf(given, now).toLocalDate());
        }
        LocalDateTime at = now.minus(HANDOVER);
        MesShift shift = shifts.stream().max(Comparator.comparing(s -> startOf(s, at))).orElse(null);
        return new ShiftView(shifts, shift == null ? null : shift.getId(), shift == null ? now.toLocalDate() : startOf(shift, at).toLocalDate());
    }

    /**
     * 报工的班次：填写的优先，其次派工的班次，都没有时报工日期与当前班次的日期相同才取当前班次（补报以前的不猜测）
     */
    Long resolve(Long shiftId, Long dispatchShiftId, Long workCenterId, LocalDate reportDate) {
        if (shiftId != null) {
            if (shiftMapper.selectById(shiftId) == null) {
                throw new BizException("mes.error.shiftDoesNotExist");
            }
            return shiftId;
        }
        if (dispatchShiftId != null) {
            return dispatchShiftId;
        }
        ShiftView current = current(workCenterId, null, LocalDateTime.now());
        return current.date().equals(reportDate) ? current.shiftId() : null;
    }

    /** 班次在 at 之前（含）最近一次开始的时间 */
    private static LocalDateTime startOf(MesShift s, LocalDateTime at) {
        LocalDateTime today = at.toLocalDate().atTime(s.getStartTime());
        return today.isAfter(at) ? today.minusDays(1) : today;
    }

    private void checkUnused(MesShift s) {
        boolean center = workCenterMapper.selectList(Wrappers.<MesWorkCenter>lambdaQuery().isNotNull(MesWorkCenter::getShiftIds)).stream()
                .anyMatch(w -> parse(w.getShiftIds()).contains(s.getId()));
        if (center || reportMapper.exists(Wrappers.<MesReport>lambdaQuery().eq(MesReport::getShiftId, s.getId()))
                || dispatchMapper.exists(Wrappers.<MesDispatch>lambdaQuery().eq(MesDispatch::getShiftId, s.getId()))) {
            throw new BizException("mes.error.shiftInUse", s.getName());
        }
    }

    static List<Long> parse(String shiftIds) {
        return StringUtils.hasText(shiftIds) ? Arrays.stream(shiftIds.split(",")).map(Long::valueOf).toList() : List.of();
    }
}
