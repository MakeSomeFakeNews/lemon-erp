import { t } from '@/locales'

/** 客户本身的备注、事项（不针对某张单据），与后端 ScmDocNoteTargets.CUSTOMER 一致 */
export const CUSTOMER_NOTE = 'scm_customer'

/** 支持备注的单据类型（与后端 ScmDocNoteTargets 一致），用于筛选和显示 */
export const DOC_NOTE_TYPES = [
  CUSTOMER_NOTE,
  'scm_quotation',
  'scm_sales',
  'scm_delivery',
  'scm_salesOut',
  'scm_salesReturn',
  'scm_purchase',
  'scm_purchaseIn',
  'scm_purchaseReturn',
  'wms_in',
  'wms_out'
]

/** 单据类型 + 单据号（客户本身的事项只显示「客户」） */
export function docLabel(note) {
  const type = t(`scm.docNote.type.${note.bizType}`)
  return note.bizType === CUSTOMER_NOTE ? type : `${type} ${note.docNo}`
}

/** 关联商品：编码 名称 规格 */
export function materialLabel(note) {
  return note.materialId ? [note.materialCode, note.materialName, note.spec].filter(Boolean).join(' ') : ''
}
