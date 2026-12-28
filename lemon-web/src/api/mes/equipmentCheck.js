import request from '@/utils/request'

const BASE = '/mes/equipment-check'

/** 点检记录：{ equipmentId, result, keyword, begin, end } */
export const pageEquipmentCheck = (params) => request.get(BASE, { params })
/** 当天点检情况：{ keyword, workCenterId } */
export const todayChecks = (params) => request.get(`${BASE}/today`, { params })
/** 月度点检表：{ month: '2026-12', workCenterId } */
export const monthChecks = (params) => request.get(`${BASE}/month`, { params })
/** 点检表单：{ equipmentId } 或 { code } */
export const checkForm = (params) => request.get(`${BASE}/form`, { params })
export const getEquipmentCheck = (id) => request.get(`${BASE}/${id}`)
/** 提交点检：{ equipmentId, remark, repair, items: [{ itemId, abnormal, value, remark }] }，返回记录 ID */
export const submitCheck = (data) => request.post(BASE, data)
export const checkItems = (equipmentId) => request.get(`${BASE}/items/${equipmentId}`)
export const saveCheckItems = (equipmentId, items) => request.put(`${BASE}/items/${equipmentId}`, { items })
