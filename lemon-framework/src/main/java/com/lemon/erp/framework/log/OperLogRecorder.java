package com.lemon.erp.framework.log;

import com.lemon.erp.common.util.ServletUtils;
import com.lemon.erp.framework.security.SecurityUtils;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;

/**
 * 在业务代码中补记一条操作日志（与 @OperLog 切面写入同一张表），用于接口内部才知道的事件，如价格管控的提示、豁免、转审批。
 * 有事务时在提交后发布（回滚的操作不留记录，失败由接口本身的 @OperLog 记录错误信息），没有事务时立即发布
 */
@Component
@RequiredArgsConstructor
public class OperLogRecorder {

    private static final int MAX_LENGTH = 2000;

    private final ApplicationEventPublisher publisher;

    /**
     * @param title   模块 / 事项（存库内容，中文）
     * @param method  来源（如「ScmSalesPriceGuard.onSave()」），便于查找
     * @param message 内容，写入「返回结果」
     */
    public void record(String title, OperType type, String method, String message) {
        HttpServletRequest request = ServletUtils.getRequest();
        OperLogEvent event = new OperLogEvent(title, type.getCode(), method,
                request == null ? null : request.getMethod(),
                request == null ? null : request.getRequestURI(),
                ServletUtils.getClientIp(request),
                SecurityUtils.getUsernameOrNull(),
                null,
                message != null && message.length() > MAX_LENGTH ? message.substring(0, MAX_LENGTH) : message,
                1, null, 0L, LocalDateTime.now());
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    publisher.publishEvent(event);
                }
            });
        } else {
            publisher.publishEvent(event);
        }
    }
}
