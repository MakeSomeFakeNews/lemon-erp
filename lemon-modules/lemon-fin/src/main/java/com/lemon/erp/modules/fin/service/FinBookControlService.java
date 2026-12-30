package com.lemon.erp.modules.fin.service;

import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.framework.data.ConcurrentInsert;
import com.lemon.erp.framework.tenant.TenantContext;
import com.lemon.erp.modules.fin.entity.FinBookControl;
import com.lemon.erp.modules.fin.mapper.FinBookControlMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Component;

import java.sql.SQLException;
import java.util.List;

/** 账套级的顺序控制。只在当前业务事务内变更，回滚时不推进成本版本 */
@Component
@RequiredArgsConstructor
class FinBookControlService {

    private static final String CLOSE = "CLOSE";
    private static final String COST = "COST";

    private final FinBookControlMapper mapper;
    private final ConcurrentInsert concurrentInsert;

    void initialize() {
        for (String kind : List.of(CLOSE, COST)) {
            ensure(kind);
        }
    }

    /** 结账和反结账先取同一把锁，另一操作尚未完成时提示稍后重试，不持有期间锁排队 */
    void lockClosing() {
        FinBookControl row = lockClosingRow(false);
        if (mapper.advance(row.getId()) != 1) {
            throw new BizException("fin.error.dataChangedRefresh");
        }
    }

    /**
     * 首次创建期间、保存科目期初与结账、反结账共用互斥行。业务单据可能早已建立可重复读快照，
     * 比较快照版本和锁定读版本；不一致时须重试整笔业务，不能用旧快照判断能否补建期间或改写期初。
     */
    void lockClosingState() {
        lockClosingState(false);
    }

    /** 只供业务单据提交前的最终复核使用，之后不再创建期间，避免共享锁升级。 */
    void lockPostingState() {
        lockClosingState(true);
    }

    private void lockClosingState(boolean posting) {
        FinBookControl snapshot = get(CLOSE);
        long revision = snapshot == null ? 0 : snapshot.getRevision();
        if (lockClosingRow(posting).getRevision() != revision) {
            throw new BizException("fin.error.periodStatusHasChangedRefresh");
        }
    }

    private FinBookControl lockClosingRow(boolean posting) {
        try {
            ensure(CLOSE);
            Long tenantId = TenantContext.currentOrPlatform();
            FinBookControl row = posting ? mapper.lockForPosting(CLOSE, tenantId) : mapper.lock(CLOSE, tenantId, true);
            if (row == null) {
                throw new BizException("fin.error.dataChangedRefresh");
            }
            return row;
        } catch (DataAccessException e) {
            // MySQL 3572 在不同驱动下可能未被 Spring 归类为锁冲突。
            if (e instanceof PessimisticLockingFailureException || e.getMostSpecificCause() instanceof SQLException sql
                    && (sql.getErrorCode() == 3572 || sql.getErrorCode() == 50200 || "55P03".equals(sql.getSQLState()))) {
                throw new BizException("fin.error.periodClosingBusy");
            }
            throw e;
        }
    }

    /** 乐观读取成本来源之前记录版本。普通库存过账仍可提交 */
    long costRevision() {
        FinBookControl row = get(COST);
        return row == null ? 0L : row.getRevision();
    }

    /** 成本来源的写入、成本核算及撤销共用截止点，返回本次写入前的版本 */
    long advanceCost() {
        ensure(COST);
        FinBookControl row = mapper.lock(COST, TenantContext.currentOrPlatform(), false);
        if (row == null || mapper.advance(row.getId()) != 1) {
            throw new BizException("fin.error.dataChangedRefresh");
        }
        return row.getRevision();
    }

    private FinBookControl get(String kind) {
        return mapper.get(kind, TenantContext.currentOrPlatform());
    }

    private void ensure(String kind) {
        if (get(kind) != null) {
            return;
        }
        FinBookControl row = new FinBookControl();
        row.setKind(kind);
        row.setRevision(0L);
        try {
            concurrentInsert.execute(row, mapper::insert);
        } catch (DuplicateKeyException ignored) {
            // 兼容尚无控制行的账套，随后通过锁定读取到另一事务已创建的记录。
        }
    }
}
