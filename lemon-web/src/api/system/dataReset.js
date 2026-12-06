import request from '@/utils/request'

/** 账套初始化页面信息：{ tenantEnabled, tenantName, confirmText, admin, otherSessions } */
export const getDataResetInfo = () => request.get('/system/data-reset')
/**
 * 执行账套初始化：{ scope: BUSINESS | ALL, confirmText, password }
 * 返回 { scope, totalRows, tables: [{ name, rows }], kickedSessions, durationMillis }；数据量大时耗时较长，不限制超时
 */
export const resetData = (data) => request.post('/system/data-reset', data, { timeout: 0 })
