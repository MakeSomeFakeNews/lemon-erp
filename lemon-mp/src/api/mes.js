import { get, post, put } from '@/utils/request'

/** 生产工单：{ current, size, woNo, keyword, status } */
export const pageWorkOrder = (params) => get('/mes/wo', params)
/** 工单详情（含工序 ops） */
export const getWorkOrder = (id) => get(`/mes/wo/${id}`)
/** 报工：{ opId, reportDate, goodQty, scrapQty, hours, remark, operatorId, equipmentId, moldId } */
export const reportWorkOrder = (id, data) => post(`/mes/wo/${id}/report`, data)
/** 派给本人或本人班组的任务：{ current, size, done, keyword } */
export const pageMyTask = (params) => get('/mes/dispatch/mine', params)
/** 任务详情，带现在可报工的数量 reportableQty 和模具 molds */
export const getMyTask = (id) => get(`/mes/dispatch/mine/${id}`)
/** 从任务报工：{ reportDate, goodQty, scrapQty, hours, remark, equipmentId, moldId } */
export const reportMyTask = (id, data) => post(`/mes/dispatch/mine/${id}/report`, data)
/** 报工记录：{ current, size, woId } */
export const pageReport = (params) => get('/mes/wo/reports', params)
/** 设备选项（登录即可访问）：未报废的设备按编码或名称分页搜索，params { keyword, workCenterId, ids, current, size }（每页最多 50） */
export const equipmentOptions = (params) => get('/mes/equipment/options', params)
/** 报工时工作中心的班次、默认班次和日期：{ workCenterId, shiftId } → { shifts, shiftId, date } */
export const currentShift = (params) => get('/mes/shift/current', params)
/** 领用到工单的模具 */
export const moldsOfWo = (woId) => get(`/mes/mold/by-wo/${woId}`)

// ---------------------------------------------------------------- 设备与质量（pkg-mes）

/** 设备台账：{ current, size, keyword, status, dueDays } */
export const pageEquipment = (params) => get('/mes/equipment', params)
export const getEquipment = (id) => get(`/mes/equipment/${id}`)
/** 今天的点检情况：{ keyword } */
export const todayChecks = (params) => get('/mes/equipment-check/today', params)
/** 点检表单：{ equipmentId } 或 { code }（扫描的设备编码） */
export const checkForm = (params) => get('/mes/equipment-check/form', params)
/** 提交点检：{ equipmentId, remark, repair, items: [{ itemId, abnormal, value, remark }] }，返回记录 ID */
export const submitCheck = (data) => post('/mes/equipment-check', data)
/** 维修 / 保养单：{ current, size, equipmentId, type, status, keyword } */
export const pageMaintenance = (params) => get('/mes/maintenance', params)
/** 新建维修 / 保养单：{ equipmentId, type, content, planDate, handler }，返回 ID */
export const addMaintenance = (data) => post('/mes/maintenance', data)
/** 开始处理：{ handler } */
export const startMaintenance = (id, data) => post(`/mes/maintenance/${id}/start`, data)
/** 完成：{ result, cost, handler } */
export const finishMaintenance = (id, data) => post(`/mes/maintenance/${id}/finish`, data)

/** 质量检验：{ current, size, type, result, keyword } */
export const pageInspection = (params) => get('/mes/inspection', params)
/** 检验单详情（含逐项结果 items） */
export const getInspection = (id) => get(`/mes/inspection/${id}`)
export const addInspection = (data) => post('/mes/inspection', data)
export const updateInspection = (id, data) => put(`/mes/inspection/${id}`, data)
/** 确认后不能修改；不合格时生成不合格品处理单 */
export const confirmInspection = (id, revision) => post(`/mes/inspection/${id}/confirm`, null, { params: { revision } })
/** 匹配检验方案与抽样结果：{ type, materialId, lotQty } → { plan, sampleQty, sampleCode, acceptQty, rejectQty } */
export const matchPlan = (params) => get('/qms/plan/match', params, { silent: true })

/** 不合格品：{ current, size, status, keyword } */
export const pageNcr = (params) => get('/qms/ncr', params)
export const getNcr = (id) => get(`/qms/ncr/${id}`)
/** 手工登记：{ source, materialId, batchNo, qty, woNo, defectType, description } */
export const addNcr = (data) => post('/qms/ncr', data)

/** 物料选项（登录即可访问）：按编码、名称、规格、条码、拼音首字母、去掉分隔符的缩写分页搜索，每页 20 条 */
export const materialOptions = (keyword, current = 1) => get('/wms/material/options', { keyword, current, size: 20 })
