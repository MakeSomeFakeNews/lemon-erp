package com.lemon.erp.modules.system.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lemon.erp.common.enums.EnableStatus;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.i18n.Messages;
import com.lemon.erp.common.result.PageResult;
import com.lemon.erp.framework.job.JobHandler;
import com.lemon.erp.framework.job.JobParams;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.framework.tenant.TenantContext;
import com.lemon.erp.modules.system.dto.JobRequest;
import com.lemon.erp.modules.system.entity.SysJob;
import com.lemon.erp.modules.system.entity.SysJobLog;
import com.lemon.erp.modules.system.entity.SysTenant;
import com.lemon.erp.modules.system.mapper.SysJobLogMapper;
import com.lemon.erp.modules.system.mapper.SysJobMapper;
import com.lemon.erp.modules.system.model.JobRunStatus;
import com.lemon.erp.modules.system.model.JobTrigger;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.scheduling.support.CronTrigger;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 定时任务调度：启动时为每个 {@link JobHandler} 建立任务记录（默认 Cron），按任务表中启用的 Cron 调度；
 * 修改 Cron、启停后立即重新调度。同一任务同一时间只运行一次，每次执行记录日志并更新最近执行情况。
 * lemon.job.enabled=false 时不自动调度（测试环境），仍可手动执行。
 * SaaS 模式下任务按租户逐个执行（每个租户在自己的租户上下文中），某个租户失败不影响其他租户，日志汇总各租户结果
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SysJobService {

    private static final int MESSAGE_MAX = 500;
    private static final Duration REFRESH_INTERVAL = Duration.ofSeconds(30);

    /** 保留不可变的注册信息，执行结果的更新不触发重新调度 */
    private record Definition(Long id, String key, String cron, String params, LocalDateTime updated) {
        static Definition of(SysJob job) {
            return new Definition(job.getId(), job.getJobKey(), job.getCron(), job.getParams(), job.getUpdateTime());
        }
    }

    private record Schedule(Definition definition, ScheduledFuture<?> future) {
    }

    private final SysJobMapper jobMapper;
    private final SysJobLogMapper logMapper;
    private final ObjectProvider<JobHandler> handlerProvider;
    private final SysTenantLookup tenantLookup;
    private final Map<String, Schedule> futures = new ConcurrentHashMap<>();
    private final Set<String> running = ConcurrentHashMap.newKeySet();
    private ThreadPoolTaskScheduler scheduler;

    @Value("${lemon.job.enabled:true}")
    private boolean enabled;

    @EventListener(ApplicationReadyEvent.class)
    public void init() {
        Map<String, SysJob> existing = jobMapper.selectList(null).stream()
                .collect(Collectors.toMap(SysJob::getJobKey, Function.identity()));
        for (JobHandler h : handlers().values()) {
            if (!existing.containsKey(h.key())) {
                SysJob job = new SysJob();
                job.setJobKey(h.key());
                // 任务表中的名称存默认语言（中文），页面按请求语言显示
                job.setName(Messages.get(Messages.DEFAULT_LOCALE, h.name()));
                job.setCron(h.defaultCron());
                job.setParams(h.defaultParams());
                job.setStatus(EnableStatus.of(h.defaultEnabled()));
                try {
                    jobMapper.insert(job);
                } catch (DuplicateKeyException e) {
                    // 两个实例首次启动时可能同时注册由同一个处理器声明的任务
                    if (!jobMapper.exists(Wrappers.<SysJob>lambdaQuery().eq(SysJob::getJobKey, h.key()))) {
                        throw e;
                    }
                }
            }
        }
        if (!enabled) {
            log.info("定时任务调度已关闭（lemon.job.enabled=false），只能手动执行");
            return;
        }
        scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(2);
        scheduler.setThreadNamePrefix("lemon-job-");
        scheduler.initialize();
        refreshSchedules();
        scheduler.scheduleWithFixedDelay(this::refreshSchedules, Instant.now().plus(REFRESH_INTERVAL), REFRESH_INTERVAL);
    }

    @PreDestroy
    public synchronized void shutdown() {
        if (scheduler != null) {
            scheduler.shutdown();
            scheduler = null;
            futures.clear();
        }
    }

    public List<SysJob> list() {
        Map<String, JobHandler> handlers = handlers();
        // 任务名称由各模块登记（消息键），按请求语言显示
        return jobMapper.selectList(Wrappers.<SysJob>lambdaQuery().orderByAsc(SysJob::getJobKey)).stream()
                .filter(j -> handlers.containsKey(j.getJobKey()))
                .peek(j -> j.setName(Messages.get(handlers.get(j.getJobKey()).name())))
                .toList();
    }

    @Transactional
    public synchronized void update(Long id, JobRequest req) {
        get(id);
        validateCron(req.cron().trim());
        jobMapper.update(Wrappers.<SysJob>lambdaUpdate()
                .set(SysJob::getCron, req.cron().trim())
                .set(SysJob::getParams, req.params())
                .set(SysJob::getStatus, req.status())
                .set(SysJob::getRemark, req.remark())
                .set(SysJob::getUpdateTime, LocalDateTime.now())
                .eq(SysJob::getId, id));
        schedule(get(id));
    }

    /** 立即执行一次（在当前请求线程中），返回执行结果 */
    public SysJobLog runNow(Long id) {
        return execute(get(id), JobTrigger.MANUAL, SecurityUtils.getUserIdOrNull(), null);
    }

    public PageResult<SysJobLog> logs(long current, long size, String jobKey) {
        Page<SysJobLog> page = logMapper.selectPage(Page.of(current, size), Wrappers.<SysJobLog>lambdaQuery()
                .eq(jobKey != null && !jobKey.isBlank(), SysJobLog::getJobKey, jobKey)
                .orderByDesc(SysJobLog::getId));
        return PageResult.of(page);
    }

    // ---------------------------------------------------------------- 内部

    private Map<String, JobHandler> handlers() {
        return handlerProvider.orderedStream().collect(Collectors.toMap(JobHandler::key, Function.identity(), (a, b) -> a));
    }

    private SysJob get(Long id) {
        SysJob job = id == null ? null : jobMapper.selectById(id);
        if (job == null) {
            throw new BizException("system.error.scheduledJobDoesNotExist");
        }
        return job;
    }

    private static void validateCron(String cron) {
        if (!CronExpression.isValidExpression(cron)) {
            throw new BizException("system.error.invalidCronExpressionFormatSecondMinute");
        }
        if (CronExpression.parse(cron).next(ZonedDateTime.now()) == null) {
            throw new BizException("system.error.cronNoNextExecution");
        }
    }

    /** 其他实例新增、修改、启停或删除任务后，同步本实例定时器。异常配置仅影响对应任务 */
    private synchronized void refreshSchedules() {
        if (scheduler == null) {
            return;
        }
        List<SysJob> jobs = jobMapper.selectList(null);
        Set<String> keys = jobs.stream().map(SysJob::getJobKey).collect(Collectors.toSet());
        futures.keySet().stream().filter(k -> !keys.contains(k)).toList().forEach(this::cancel);
        for (SysJob job : jobs) {
            try {
                schedule(job);
            } catch (RuntimeException e) {
                cancel(job.getJobKey());
                log.warn("定时任务 {} 无法调度，请检查配置：{}", job.getJobKey(), e.getMessage());
            }
        }
    }

    private void cancel(String key) {
        Schedule old = futures.remove(key);
        if (old != null) {
            old.future().cancel(false);
        }
    }

    private void schedule(SysJob job) {
        String key = job.getJobKey();
        if (scheduler == null || job.getStatus() != EnableStatus.ENABLED || !handlers().containsKey(key)) {
            cancel(key);
            return;
        }
        Definition definition = Definition.of(job);
        Schedule old = futures.get(key);
        if (old != null && old.definition().equals(definition) && !old.future().isDone()) {
            return;
        }
        validateCron(definition.cron());
        CronTrigger trigger = new CronTrigger(definition.cron());
        // 使用计划触发时刻认领，线程延迟到下一秒也仍是同一次触发。
        AtomicReference<Instant> due = new AtomicReference<>();
        ScheduledFuture<?> future = scheduler.schedule(() -> fire(definition, due.get()), context -> {
            Instant next = trigger.nextExecution(context);
            due.set(next);
            return next;
        });
        if (future == null) {
            throw new BizException("system.error.cronNoNextExecution");
        }
        futures.put(key, new Schedule(definition, future));
        if (old != null) {
            old.future().cancel(false);
        }
    }

    private void fire(Definition definition, Instant due) {
        SysJob latest = jobMapper.selectOne(Wrappers.<SysJob>lambdaQuery().eq(SysJob::getJobKey, definition.key()));
        if (latest == null || latest.getStatus() != EnableStatus.ENABLED || !definition.equals(Definition.of(latest))) {
            return;
        }
        execute(latest, JobTrigger.SCHEDULE, null, LocalDateTime.ofInstant(due, ZoneId.systemDefault()));
    }

    /** 认领时再次核对启用状态和配置，只有一个实例能把最近执行时间推进到本次触发时刻 */
    private boolean claim(SysJob job, LocalDateTime due, LocalDateTime start) {
        return jobMapper.update(Wrappers.<SysJob>lambdaUpdate()
                .set(SysJob::getLastRunTime, start)
                .set(SysJob::getLastStatus, null)
                .set(SysJob::getLastMessage, null)
                .eq(SysJob::getId, job.getId()).eq(SysJob::getStatus, EnableStatus.ENABLED)
                .eq(SysJob::getCron, job.getCron())
                .eq(job.getParams() != null, SysJob::getParams, job.getParams()).isNull(job.getParams() == null, SysJob::getParams)
                .eq(job.getUpdateTime() != null, SysJob::getUpdateTime, job.getUpdateTime()).isNull(job.getUpdateTime() == null, SysJob::getUpdateTime)
                .and(w -> w.isNull(SysJob::getLastRunTime).or().lt(SysJob::getLastRunTime, due))) == 1;
    }

    private SysJobLog execute(SysJob job, JobTrigger trigger, Long userId, LocalDateTime due) {
        JobHandler handler = handlers().get(job.getJobKey());
        if (handler == null) {
            throw new BizException("system.error.jobNoLongerExists", job.getName());
        }
        if (!running.add(job.getJobKey())) {
            throw new BizException("system.error.jobRunning", Messages.get(handler.name()));
        }
        try {
            LocalDateTime start = LocalDateTime.now().withNano(0);
            if (trigger == JobTrigger.SCHEDULE && !claim(job, due, start)) {
                return null;
            }
            return run(job, handler, trigger, userId, start);
        } finally {
            running.remove(job.getJobKey());
        }
    }

    private SysJobLog run(SysJob job, JobHandler handler, JobTrigger trigger, Long userId, LocalDateTime startTime) {
        SysJobLog entry = new SysJobLog();
        entry.setJobKey(job.getJobKey());
        entry.setTriggerType(trigger);
        entry.setStartTime(startTime);
        entry.setCreateBy(userId);
        long start = System.currentTimeMillis();
        try {
            TenantRun result = runForTenants(handler, new JobParams(job.getParams()));
            entry.setStatus(result.failed() ? JobRunStatus.FAILED : JobRunStatus.SUCCESS);
            entry.setMessage(truncate(result.message()));
        } catch (RuntimeException e) {
            log.warn("定时任务 {} 执行失败", job.getJobKey(), e);
            entry.setStatus(JobRunStatus.FAILED);
            entry.setMessage(truncate(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
        entry.setCostMs(System.currentTimeMillis() - start);
        logMapper.insert(entry);
        jobMapper.update(Wrappers.<SysJob>lambdaUpdate()
                .set(SysJob::getLastRunTime, entry.getStartTime())
                .set(SysJob::getLastStatus, entry.getStatus())
                .set(SysJob::getLastMessage, entry.getMessage())
                .eq(SysJob::getId, job.getId())
                .and(w -> w.isNull(SysJob::getLastRunTime).or().le(SysJob::getLastRunTime, startTime)));
        return entry;
    }

    private record TenantRun(boolean failed, String message) {
    }

    private TenantRun runForTenants(JobHandler handler, JobParams params) {
        if (!tenantLookup.isEnabled()) {
            return new TenantRun(false, TenantContext.callAs(TenantContext.PLATFORM_TENANT_ID, () -> handler.run(params)));
        }
        boolean failed = false;
        List<String> messages = new ArrayList<>();
        for (SysTenant tenant : tenantLookup.listActive()) {
            try {
                messages.add(tenant.getName() + "：" + TenantContext.callAs(tenant.getId(), () -> handler.run(params)));
            } catch (RuntimeException e) {
                log.warn("定时任务 {} 在租户 {} 执行失败", handler.key(), tenant.getId(), e);
                failed = true;
                messages.add(tenant.getName() + "：失败 " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage())); // i18n-ignore 存入执行日志
            }
        }
        return new TenantRun(failed, String.join("；", messages));
    }

    private static String truncate(String s) {
        return s != null && s.length() > MESSAGE_MAX ? s.substring(0, MESSAGE_MAX) : s;
    }
}
