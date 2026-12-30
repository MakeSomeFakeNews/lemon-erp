package com.lemon.erp.modules.fin.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.i18n.Messages;
import com.lemon.erp.framework.period.BizPeriodGuard;
import com.lemon.erp.framework.tenant.TenantContext;
import com.lemon.erp.modules.fin.entity.FinCostRun;
import com.lemon.erp.modules.fin.mapper.FinCostRunMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDate;
import java.util.TreeMap;
import java.util.TreeSet;

import static com.lemon.erp.modules.fin.model.FinConstants.periodOf;

/**
 * 业务单据的期间锁：已结账的期间不能再录入业务；已核算成本的期间不能再发生库存变动（否则成本与库存流水不一致），
 * 需要先撤销该期间的成本核算
 */
@Component
@RequiredArgsConstructor
public class FinBizPeriodGuard implements BizPeriodGuard {

    private final FinPeriodService periodService;
    private final FinCostRunMapper costRunMapper;
    private final FinBookControlService bookControl;

    /**
     * docName 为调用方传入的单据名称的消息键（由调用方的模块登记），在此按请求语言取消息；不是键的文字原样显示。
     * 写事务中还会在提交前与结账互斥复核，防止检查之后、写入之前期间被结账
     */
    @Override
    public void checkOpen(LocalDate bizDate, String docName) {
        if (bizDate == null) {
            return;
        }
        requireOpen(periodOf(bizDate), docName);
        if (TransactionSynchronizationManager.isActualTransactionActive() && TransactionSynchronizationManager.isSynchronizationActive()
                && !TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            posting().periods.add(periodOf(bizDate));
        }
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void checkStockOpen(LocalDate bizDate, String docName) {
        if (bizDate == null) {
            return;
        }
        int period = periodOf(bizDate);
        requireOpen(period, docName);
        if (costRunMapper.exists(Wrappers.<FinCostRun>lambdaQuery().ge(FinCostRun::getPeriod, period))) {
            throw new BizException("fin.error.costsHaveCalculatedBusinessDatePeriod", format(period), Messages.get(docName));
        }
        Posting posting = posting();
        posting.periods.add(period);
        posting.stock.putIfAbsent(period, docName);
    }

    private void requireOpen(int period, String docName) {
        if (periodService.isClosed(period)) {
            throw new BizException("fin.error.hasClosedBusinessDatePeriodNo", format(period), Messages.get(docName));
        }
    }

    /**
     * 在业务事务提交前才取截止锁，避免先锁整个账套再等待物料、库位或工单。
     * 一个事务内的多笔业务统一检查，任一期已结账、已核算则整笔业务回滚
     */
    private Posting posting() {
        Long tenant = TenantContext.currentOrPlatform();
        return TransactionSynchronizationManager.getSynchronizations().stream()
                .filter(Posting.class::isInstance).map(Posting.class::cast)
                .filter(p -> p.tenant.equals(tenant)).findFirst().orElseGet(() -> {
                    Posting p = new Posting(tenant);
                    TransactionSynchronizationManager.registerSynchronization(p);
                    return p;
                });
    }

    private final class Posting implements TransactionSynchronization {
        private final Long tenant;
        /** 全部业务日期所在期间：提交前未结账 */
        private final TreeSet<Integer> periods = new TreeSet<>();
        /** 其中影响存货成本的期间 → 单据名称：提交前未核算成本 */
        private final TreeMap<Integer, String> stock = new TreeMap<>();

        Posting(Long tenant) {
            this.tenant = tenant;
        }

        @Override
        public int getOrder() {
            // 在 MyBatis 刷新事务会话前执行，版本和实际流水在同一次 JDBC 提交中生效。
            return Ordered.HIGHEST_PRECEDENCE;
        }

        @Override
        public void beforeCommit(boolean readOnly) {
            TenantContext.runAs(tenant, () -> {
                periodService.lockPostingPeriods(periods);
                if (stock.isEmpty()) {
                    return;
                }
                bookControl.advanceCost();
                Integer last = costRunMapper.latestPeriodForUpdate();
                if (last != null && stock.firstKey() <= last) {
                    throw new BizException("fin.error.costsHaveCalculatedBusinessDatePeriod",
                            format(stock.firstKey()), Messages.get(stock.firstEntry().getValue()));
                }
            });
        }
    }

    private static String format(int period) {
        return Messages.get("fin.text.message", period / 100, period % 100);
    }
}
