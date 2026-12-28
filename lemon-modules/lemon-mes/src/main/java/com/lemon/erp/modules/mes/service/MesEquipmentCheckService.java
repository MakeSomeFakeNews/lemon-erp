package com.lemon.erp.modules.mes.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.result.PageResult;
import com.lemon.erp.framework.data.DetailLines;
import com.lemon.erp.framework.message.MessageCategory;
import com.lemon.erp.framework.message.MessageSender;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.modules.mes.dto.EquipmentCheckRequests;
import com.lemon.erp.modules.mes.dto.EquipmentCheckViews;
import com.lemon.erp.modules.mes.entity.MesCheckItem;
import com.lemon.erp.modules.mes.entity.MesEquipment;
import com.lemon.erp.modules.mes.entity.MesEquipmentCheck;
import com.lemon.erp.modules.mes.entity.MesEquipmentCheckItem;
import com.lemon.erp.modules.mes.mapper.MesCalendarMapper;
import com.lemon.erp.modules.mes.mapper.MesCheckItemMapper;
import com.lemon.erp.modules.mes.mapper.MesEquipmentCheckItemMapper;
import com.lemon.erp.modules.mes.mapper.MesEquipmentCheckMapper;
import com.lemon.erp.modules.mes.mapper.MesWorkCenterMapper;
import com.lemon.erp.modules.mes.model.CheckMethod;
import com.lemon.erp.modules.mes.model.CheckResult;
import com.lemon.erp.modules.mes.model.EquipmentStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * 设备点检：每台设备设置点检项目，操作工扫码逐项填写。
 * <ul>
 *   <li>判断项目填正常 / 异常，数值项目超出上下限为异常；至少一项异常时整张记录为异常，通知设备维护人员</li>
 *   <li>异常时可直接报修：设备已有未完成的维修单时关联它，否则生成维修单</li>
 *   <li>当天需要点检的设备：设置了点检项目、运行中，且所属工作中心按工作日历当天开工</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class MesEquipmentCheckService {

    /** 附件的业务类型 */
    public static final String RECORD = "mes_equipment_check";

    private static final String LINK = "/mes/equipment-check";

    private final MesEquipmentCheckMapper checkMapper;
    private final MesEquipmentCheckItemMapper checkItemMapper;
    private final MesCheckItemMapper itemMapper;
    private final MesEquipmentService equipmentService;
    private final MesWorkCenterMapper workCenterMapper;
    private final MesCalendarMapper calendarMapper;
    private final MessageSender messageSender;

    /** 设备的点检项目 */
    public List<MesCheckItem> items(Long equipmentId) {
        return itemMapper.selectList(Wrappers.<MesCheckItem>lambdaQuery().eq(MesCheckItem::getEquipmentId, equipmentId).orderByAsc(MesCheckItem::getSeq));
    }

    /** 保存点检项目（整体替换），已有的点检记录不变 */
    @Transactional
    public void saveItems(Long equipmentId, EquipmentCheckRequests.Items req) {
        equipmentService.get(equipmentId);
        List<MesCheckItem> items = new ArrayList<>();
        for (EquipmentCheckRequests.Item r : req.items()) {
            boolean number = r.method() == CheckMethod.NUMBER;
            if (number && r.lowerLimit() == null && r.upperLimit() == null) {
                throw new BizException("mes.error.checkItemLimitRequired", r.name());
            }
            if (number && r.lowerLimit() != null && r.upperLimit() != null && r.lowerLimit().compareTo(r.upperLimit()) > 0) {
                throw new BizException("mes.error.checkItemLimitReversed", r.name());
            }
            MesCheckItem i = new MesCheckItem();
            i.setSeq(items.size() + 1);
            i.setName(r.name().trim());
            i.setMethod(r.method());
            i.setStandard(r.standard());
            i.setLowerLimit(number ? r.lowerLimit() : null);
            i.setUpperLimit(number ? r.upperLimit() : null);
            i.setUnit(number ? r.unit() : null);
            items.add(i);
        }
        DetailLines.replace(itemMapper, MesCheckItem::getEquipmentId, equipmentId, items, MesCheckItem::setEquipmentId, itemMapper::insertBatch);
    }

    /** 点检表单，按设备 ID 或扫描的设备编码 */
    public EquipmentCheckViews.Form form(Long equipmentId, String code) {
        MesEquipment e = equipmentId != null ? equipmentService.get(equipmentId) : equipmentService.getByCode(code);
        List<MesCheckItem> items = items(e.getId());
        if (items.isEmpty()) {
            throw new BizException("mes.error.equipmentHasNoCheckItems", e.getName());
        }
        return new EquipmentCheckViews.Form(e.getId(), e.getCode(), e.getName(), e.getLocation(), e.getStatus(), items);
    }

    @Transactional
    public Long submit(EquipmentCheckRequests.Submit req) {
        MesEquipment e = equipmentService.get(req.equipmentId());
        if (e.getStatus() == EquipmentStatus.SCRAPPED) {
            throw new BizException("mes.error.equipmentHasScrapped");
        }
        Map<Long, EquipmentCheckRequests.Line> lines = req.items().stream()
                .collect(Collectors.toMap(EquipmentCheckRequests.Line::itemId, Function.identity(), (a, b) -> b));
        List<MesCheckItem> items = items(e.getId());
        if (items.size() != lines.size() || items.stream().anyMatch(i -> !lines.containsKey(i.getId()))) {
            throw new BizException("mes.error.checkItemsChanged");
        }
        List<MesEquipmentCheckItem> results = items.stream().map(i -> judge(i, lines.get(i.getId()))).toList();
        List<MesEquipmentCheckItem> abnormal = results.stream().filter(r -> r.getResult() == CheckResult.ABNORMAL).toList();

        MesEquipmentCheck check = new MesEquipmentCheck();
        check.setEquipmentId(e.getId());
        check.setCheckDate(LocalDate.now());
        check.setResult(abnormal.isEmpty() ? CheckResult.NORMAL : CheckResult.ABNORMAL);
        check.setRemark(req.remark());
        check.setCreateBy(SecurityUtils.getUserId());
        if (!abnormal.isEmpty() && Boolean.TRUE.equals(req.repair())) {
            check.setMaintenanceId(equipmentService.repairOfCheck(e.getId(), describe(abnormal)));
        }
        checkMapper.insert(check);
        results.forEach(r -> r.setCheckId(check.getId()));
        checkItemMapper.insertBatch(results);
        if (!abnormal.isEmpty()) {
            messageSender.sendToPermission("mes:maintain:handle", MessageSender.Message.of(MessageCategory.ALERT,
                    "设备点检异常：" + e.getCode() + " " + e.getName(), describe(abnormal), // i18n-ignore
                    check.getMaintenanceId() == null ? LINK : "/mes/maintenance"));
        }
        return check.getId();
    }

    public PageResult<MesEquipmentCheck> page(long current, long size, EquipmentCheckRequests.Query query) {
        Page<MesEquipmentCheck> page = Page.of(current, size);
        checkMapper.selectPageList(page, query);
        return PageResult.of(page);
    }

    public MesEquipmentCheck detail(Long id) {
        MesEquipmentCheck check = checkMapper.selectDetail(id);
        if (check == null) {
            throw new BizException("mes.error.equipmentCheckDoesNotExist");
        }
        check.setItems(checkItemMapper.selectList(Wrappers.<MesEquipmentCheckItem>lambdaQuery()
                .eq(MesEquipmentCheckItem::getCheckId, id).orderByAsc(MesEquipmentCheckItem::getSeq)));
        return check;
    }

    /** 当天点检情况 */
    public List<EquipmentCheckViews.Today> today(String keyword, Long workCenterId) {
        LocalDate today = LocalDate.now();
        List<EquipmentCheckViews.Today> rows = checkMapper.selectToday(today, keyword == null ? null : keyword.trim(), workCenterId);
        if (!rows.isEmpty()) {
            WorkCalendar calendar = new WorkCalendar(workCenterMapper, calendarMapper, today, today);
            rows.forEach(r -> r.setRequired(r.getStatus() == EquipmentStatus.RUNNING && works(calendar, r.getWorkCenterId(), today)));
        }
        return rows;
    }

    /** 当天需要点检、还没有点检的设备 */
    public List<EquipmentCheckViews.Today> unchecked() {
        return today(null, null).stream().filter(r -> Boolean.TRUE.equals(r.getRequired()) && r.getCheckId() == null).toList();
    }

    /** 月度点检表 */
    public List<EquipmentCheckViews.MonthRow> month(YearMonth month, Long workCenterId) {
        LocalDate begin = month.atDay(1);
        LocalDate end = month.atEndOfMonth();
        LocalDate until = end.isAfter(LocalDate.now()) ? LocalDate.now() : end;
        Map<Long, Map<Integer, CheckResult>> days = new HashMap<>();
        checkMapper.selectDays(begin, end).forEach(d -> days.computeIfAbsent(d.getEquipmentId(), k -> new TreeMap<>())
                .put(d.getCheckDate().getDayOfMonth(), d.getAbnormal() > 0 ? CheckResult.ABNORMAL : CheckResult.NORMAL));
        WorkCalendar calendar = new WorkCalendar(workCenterMapper, calendarMapper, begin, end);
        return checkMapper.selectToday(LocalDate.now(), null, workCenterId).stream().map(e -> new EquipmentCheckViews.MonthRow(e.getEquipmentId(),
                e.getCode(), e.getName(), e.getWorkCenterName(), days.getOrDefault(e.getEquipmentId(), Map.of()),
                until.isBefore(begin) ? List.of() : IntStream.rangeClosed(1, until.getDayOfMonth())
                        .filter(d -> !month.atDay(d).isBefore(e.getStartDate()) && works(calendar, e.getWorkCenterId(), month.atDay(d))).boxed().toList())).toList();
    }

    // ---------------------------------------------------------------- 内部

    private static boolean works(WorkCalendar calendar, Long workCenterId, LocalDate date) {
        return calendar.perResource(workCenterId, date).signum() > 0;
    }

    private static MesEquipmentCheckItem judge(MesCheckItem i, EquipmentCheckRequests.Line line) {
        MesEquipmentCheckItem r = new MesEquipmentCheckItem();
        r.setSeq(i.getSeq());
        r.setName(i.getName());
        r.setMethod(i.getMethod());
        r.setStandard(i.getStandard());
        r.setLowerLimit(i.getLowerLimit());
        r.setUpperLimit(i.getUpperLimit());
        r.setUnit(i.getUnit());
        r.setRemark(StringUtils.hasText(line.remark()) ? line.remark().trim() : null);
        boolean abnormal;
        if (i.getMethod() == CheckMethod.NUMBER) {
            BigDecimal v = line.value();
            if (v == null) {
                throw new BizException("mes.error.checkItemNotFilled", i.getName());
            }
            r.setCheckValue(v);
            abnormal = i.getLowerLimit() != null && v.compareTo(i.getLowerLimit()) < 0 || i.getUpperLimit() != null && v.compareTo(i.getUpperLimit()) > 0;
        } else {
            if (line.abnormal() == null) {
                throw new BizException("mes.error.checkItemNotFilled", i.getName());
            }
            abnormal = line.abnormal();
        }
        r.setResult(abnormal ? CheckResult.ABNORMAL : CheckResult.NORMAL);
        return r;
    }

    /** 异常说明，如「油位：偏低；温度 95 ℃」，作为维修单内容，不超过 255 字 */
    private static String describe(List<MesEquipmentCheckItem> abnormal) {
        String text = "点检异常：" + abnormal.stream().map(r -> r.getName() // i18n-ignore
                + (r.getCheckValue() == null ? "" : " " + r.getCheckValue().stripTrailingZeros().toPlainString() + (r.getUnit() == null ? "" : " " + r.getUnit()))
                + (r.getRemark() == null ? "" : "，" + r.getRemark())).collect(Collectors.joining("；"));
        return text.length() > 255 ? text.substring(0, 255) : text;
    }
}
