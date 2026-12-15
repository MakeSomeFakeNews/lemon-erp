import request from '@/utils/request'

/** silent：失败时不提示（如流程详情中展示的单据附件，单据可能已删除） */
export const listAttachment = (bizType, bizId, silent = false) => request.get('/system/attachment', { params: { bizType, bizId }, silent })
export const uploadAttachment = (bizType, bizId, file) => {
  const data = new FormData()
  data.append('bizType', bizType)
  data.append('bizId', bizId)
  data.append('file', file)
  return request.post('/system/attachment', data, { timeout: 120000 })
}
/** 下载为 Blob（需要登录态，不能直接用链接） */
export const downloadAttachment = (id) =>
  request.get(`/system/attachment/${id}/download`, { responseType: 'blob', timeout: 120000 })
export const deleteAttachment = (id) => request.delete(`/system/attachment/${id}`)
export const updateAttachmentRemark = (id, remark) => request.put(`/system/attachment/${id}/remark`, { remark })
