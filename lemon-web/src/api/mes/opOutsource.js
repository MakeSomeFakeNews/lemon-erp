import request from '@/utils/request'

const BASE = '/mes/op-outsource'

/** 工序委外单：{ status, supplierId, keyword, overdue } */
export const pageOpOutsource = (params) => request.get(BASE, { params })
/** 加工商在制（含收回待检） */
export const pageAtSupplier = (params) => request.get(`${BASE}/at-supplier`, { params })
/** 可以委外的工序：{ supplierId, keyword, all, excludeOrderId } */
export const opOutsourceCandidates = (params) => request.get(`${BASE}/candidates`, { params })
/** 详情：含明细 items、收发记录 logs */
export const getOpOutsource = (id) => request.get(`${BASE}/${id}`)
export const addOpOutsource = (data) => request.post(BASE, data)
export const updateOpOutsource = (id, data) => request.put(`${BASE}/${id}`, data)
export const deleteOpOutsource = (id) => request.delete(`${BASE}/${id}`)
/** 提交，返回是否进入审批 */
export const submitOpOutsource = (id) => request.post(`${BASE}/${id}/submit`)
export const closeOpOutsource = (id) => request.post(`${BASE}/${id}/close`)
/** 发出 / 收回：{ bizDate, remark, items: [{ itemId, qty, scrapQty, returnedQty }] }，返回收发单号 */
export const sendOpOutsource = (id, data) => request.post(`${BASE}/${id}/send`, data)
export const receiveOpOutsource = (id, data) => request.post(`${BASE}/${id}/receive`, data)
/** 撤销收发记录 */
export const revokeOpOutsourceLog = (logId) => request.delete(`${BASE}/log/${logId}`)
