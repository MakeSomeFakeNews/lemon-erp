package com.lemon.erp.modules.fin.service;

import com.lemon.erp.framework.data.ConcurrentInsert;
import com.lemon.erp.modules.fin.model.PeriodStatus;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.result.PageResult;
import com.lemon.erp.modules.fin.entity.FinPeriod;
import com.lemon.erp.modules.fin.mapper.FinPeriodMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static com.lemon.erp.modules.fin.model.FinConstants.toYearMonth;

/**
 * 会计期间：凭证日期所在月份，首次录入凭证时自动创建（未结账）。结账、反结账见 {@link FinCloseService}
 */
@Service
@RequiredArgsConstructor
public class FinPeriodService {

    private final ConcurrentInsert concurrentInsert;
    private final FinPeriodMapper periodMapper;
    private final FinBookControlService bookControl;

    public PageResult<FinPeriod> page(long current, long size) {
        Page<FinPeriod> page = Page.of(current, size);
        periodMapper.selectPageList(page);
        return PageResult.of(page);
    }

    /** 分配期间的下一个凭证号：期间不存在时创建；已结账报错。在新增凭证的事务中执行，流水行锁到事务结束 */
    @Transactional(propagation = Propagation.MANDATORY)
    public int nextVoucherSeq(int period) {
        ensure(period);
        if (periodMapper.nextSeq(period) == 0) {
            throw new BizException("fin.error.periodClosedVouchersNoLongerEntered", period);
        }
        return get(period).getVoucherSeq();
    }

    /** 月末处理先锁期间，再检查凭证和计算发生额。调用方用 READ_COMMITTED 读取等待期间提交的业务数据 */
    @Transactional(propagation = Propagation.MANDATORY)
    public FinPeriod lock(int period) {
        ensure(period);
        return periodMapper.selectForUpdate(period);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void lockOpen(int period) {
        checkOpen(lock(period));
    }

    /** 项目按增量月结，空跑不创建会计期间。首张凭证写入时仍须通过 nextVoucherSeq 的未结账条件 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockExistingOpen(int period) {
        lockPeriods(List.of(period), false);
    }

    /** 业务单据提交前复核，不创建期间。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockPostingPeriods(Collection<Integer> periods) {
        lockPeriods(periods, true);
    }

    private void lockPeriods(Collection<Integer> periods, boolean posting) {
        Set<Integer> existing = periodMapper.selectList(Wrappers.<FinPeriod>lambdaQuery()
                        .select(FinPeriod::getPeriod).in(FinPeriod::getPeriod, periods))
                .stream().map(FinPeriod::getPeriod).collect(Collectors.toSet());
        // 先保护空白月份，再按期间升序锁已有行。避免锁定不存在的期间产生间隙锁，
        // 也不能在可重复读旧快照上直接判断后续期间是否已关闭。
        TreeSet<Integer> ordered = new TreeSet<>(periods);
        if (!existing.containsAll(ordered)) {
            if (posting) {
                bookControl.lockPostingState();
            } else {
                bookControl.lockClosingState();
            }
            checkOpen(ordered.first());
        }
        for (Integer period : ordered) {
            if (existing.contains(period)) {
                checkOpen(periodMapper.selectForUpdate(period));
            }
        }
    }

    /** 最后一个已结账期间及以前均视为封账，包括未建期间的空白月份 */
    public void checkOpen(int period) {
        if (isClosed(period)) {
            throw new BizException("fin.error.periodClosedVouchersNoLongerEntered", period);
        }
    }

    private void checkOpen(FinPeriod p) {
        if (p != null && p.getStatus() == PeriodStatus.CLOSED) {
            throw new BizException("fin.error.periodClosedVouchersNoLongerEntered", p.getPeriod());
        }
    }

    public boolean isClosed(int period) {
        return periodMapper.exists(Wrappers.<FinPeriod>lambdaQuery()
                .eq(FinPeriod::getStatus, PeriodStatus.CLOSED).ge(FinPeriod::getPeriod, period));
    }

    FinPeriod get(int period) {
        return periodMapper.selectOne(Wrappers.<FinPeriod>lambdaQuery().eq(FinPeriod::getPeriod, period));
    }

    /** 期间不存在时创建（并发时另一个事务先创建也没关系） */
    private void ensure(int period) {
        toYearMonth(period);
        FinPeriod existing = get(period);
        if (existing != null) {
            // 正常期间仍由期间行及未结账条件控制；兼容旧库已有的倒序开放记录。
            if (existing.getStatus() == PeriodStatus.OPEN) {
                checkOpen(period);
            }
            return;
        }
        bookControl.lockClosingState();
        checkOpen(period);
        FinPeriod p = new FinPeriod();
        p.setPeriod(period);
        p.setStatus(PeriodStatus.OPEN);
        p.setVoucherSeq(0);
        try {
            concurrentInsert.execute(p, periodMapper::insert);
        } catch (DuplicateKeyException ignored) {
            // 另一事务已创建。后续用锁定读或条件更新取得最新记录。
        }
    }
}
