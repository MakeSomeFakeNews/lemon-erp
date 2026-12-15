import request from '@/utils/request'

/** 单据备注与待处理事项：bizType 为 scm_sales、scm_salesOut、scm_customer 等 */
export const listDocNote = (bizType, bizId) => request.get('/scm/doc-note', { params: { bizType, bizId } })
export const getDocNote = (id) => request.get(`/scm/doc-note/${id}`)
export const listDocNoteLogs = (id) => request.get(`/scm/doc-note/${id}/logs`)
export const addDocNote = (bizType, bizId, data) => request.post('/scm/doc-note', data, { params: { bizType, bizId } })
export const updateDocNote = (id, data) => request.put(`/scm/doc-note/${id}`, data)
export const deleteDocNote = (id) => request.delete(`/scm/doc-note/${id}`)
/** 事项处理：action 为 assign / process / finish / cancel / reopen，data 为 { content, assigneeId } */
export const handleDocIssue = (id, action, data) => request.post(`/scm/doc-note/${id}/${action}`, data || {})

export const pageDocIssue = (params) => request.get('/scm/doc-issue', { params })
/** 往来对账单中出入库单相关的备注，按单据号分组 */
export const tradeDocNotes = (customer, partnerId, docNos) =>
  request.post('/scm/doc-issue/trade-docs', docNos, { params: { customer, partnerId } })
/** 销售出库前的暂缓发货提示：{ control, items } */
export const holdShipments = (customerId, orderId) => request.get('/scm/doc-issue/holds', { params: { customerId, orderId } })
