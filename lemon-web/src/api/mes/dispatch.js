import request from '@/utils/request'

const BASE = '/mes/dispatch'

/** 派工单：{ status, userId, deptId, workCenterId, keyword, planBegin, planEnd } */
export const pageDispatch = (params) => request.get(BASE, { params })
/** 可以派工的工序：{ keyword, workCenterId } */
export const dispatchCandidates = (params) => request.get(`${BASE}/candidates`, { params })
/** 派工：{ items: [{ woId, opId, userId, deptId, equipmentId, qty, planDate, remark }] } */
export const addDispatch = (data) => request.post(BASE, data)
export const updateDispatch = (id, data) => request.put(`${BASE}/${id}`, data)
export const cancelDispatch = (id) => request.delete(`${BASE}/${id}`)
/** 派给本人或本人班组的任务：{ done, keyword } */
export const pageMyTask = (params) => request.get(`${BASE}/mine`, { params })
/** 任务详情，带现在可报工的数量和模具 */
export const getMyTask = (id) => request.get(`${BASE}/mine/${id}`)
export const reportMyTask = (id, data) => request.post(`${BASE}/mine/${id}/report`, data)
