package com.lemon.erp.framework.file;

/**
 * 业务数据中引用的公开图片 URL
 *
 * @param tenantId 引用它的租户（多个租户引用同一 URL 时取最小的）
 */
public record ImageRef(String url, Long tenantId) {
}
