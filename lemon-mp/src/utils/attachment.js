import { BASE_URL, get } from '@/utils/request'
import { getToken } from '@/utils/auth'

/**
 * 业务附件（各分包共用）：附件下载要带登录令牌，不能直接作为 <image> 的地址，先用 uni.downloadFile 下载为临时文件。
 * 同一附件只下载一次（按附件 ID 缓存临时路径，小程序关闭后临时文件失效，缓存随之清空）
 */
const cache = new Map()

/** 单据的附件列表（权限按业务类型和单据校验，审批人可以查看所审批单据的附件）；silent：失败时不提示（单据可能已删除） */
export const listAttachments = (bizType, bizId, silent = false) => get('/system/attachment', { bizType, bizId }, { silent })

export const isImageAttachment = (a) => (a.contentType || '').startsWith('image/') || /\.(jpe?g|png|gif|webp|bmp|heic)$/i.test(a.fileName || '')

/** 下载为临时文件，失败返回 null */
export function downloadAttachment(id) {
  if (!cache.has(id)) {
    cache.set(
      id,
      new Promise((resolve) => {
        uni.downloadFile({
          url: `${BASE_URL}/system/attachment/${id}/download`,
          header: { Authorization: `Bearer ${getToken()}` },
          success: (r) => resolve(r.statusCode === 200 ? r.tempFilePath : null),
          fail: () => resolve(null)
        })
      }).then((path) => {
        if (!path) cache.delete(id)
        return path
      })
    )
  }
  return cache.get(id)
}

/** 打开非图片附件（PDF、Word、Excel 等），返回是否成功 */
export async function openAttachmentFile(a) {
  const path = await downloadAttachment(a.id)
  if (!path) return false
  return new Promise((resolve) => uni.openDocument({ filePath: path, showMenu: true, success: () => resolve(true), fail: () => resolve(false) }))
}
