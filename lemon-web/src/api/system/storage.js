import request from '@/utils/request'

// 存储配置（平台专属）：S3 兼容对象存储
/** 全部配置：[{ id, name, vendor, endpoint, region, bucket, accessKey, secretKeyMask, pathStyle, publicDomain, pathPrefix, isDefault, used, attachmentCount, remark }] */
export const listStorage = () => request.get('/system/storage')
export const getStorage = (id) => request.get(`/system/storage/${id}`)
/** 新建，返回配置 ID */
export const addStorage = (data) => request.post('/system/storage', data)
/** 修改：secretKey 为空表示不改 */
export const updateStorage = (id, data) => request.put(`/system/storage/${id}`, data)
export const deleteStorage = (id) => request.delete(`/system/storage/${id}`)
/** 测试连通：用表单中的配置上传、读回并删除一个小文件；修改时 secretKey 为空则用已保存的 */
export const testStorage = (data, id) => request.post('/system/storage/test', data, { params: { id } })
/** 设为当前使用（先测试连通） */
export const setCurrentStorage = (id) => request.put(`/system/storage/${id}/current`)
/** 改用本地磁盘 */
export const useLocalStorage = () => request.put('/system/storage/local')
/** 本地磁盘中待迁移的文件：{ attachments, images, current } */
export const migrationSummary = () => request.get('/system/storage/migration')
/** 迁移一批本地文件：{ databaseTenantId, attachmentAfter, imageAfter } → { migrated, missing, databaseTenantId, attachmentAfter, imageAfter, done } */
export const migrateStorage = (cursor) => request.post('/system/storage/migration', cursor, { timeout: 300000 })
