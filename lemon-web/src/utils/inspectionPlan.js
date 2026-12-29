import { InspectionStatus, ItemMethod } from '../constants/enums'

/** 比较已录入的方案和本次匹配结果。旧草稿也要检查项目集合，防止沿用失配项目的判定。 */
export function planChanged(saved, items, plan, reviewed) {
  if (saved?.status !== InspectionStatus.DRAFT || !saved.planId) return false
  const bound = reviewed || saved
  if (bound.planId !== plan.id || Number(bound.planRevision ?? 0) !== Number(plan.revision)) return true
  const ids = new Set(items.map(i => i.planItemId))
  return ids.size !== items.length || ids.size !== plan.items.length || plan.items.some(p => !ids.has(p.id))
}

/** 重排时按项目 ID 恢复录入数据；未录入的不合格数必须留空。 */
export function matchItems(plan, items) {
  const prior = new Map(items.map(i => [i.planItemId, i]))
  return plan.items.map(p => {
    const old = prior.get(p.id)
    return {
      planItemId: p.id,
      name: p.name,
      method: p.method,
      standard: p.standard,
      lowerLimit: p.lowerLimit,
      upperLimit: p.upperLimit,
      unit: p.unit,
      critical: p.critical === 1,
      measuredText: old?.measuredText ?? old?.measured ?? '',
      defectCount: old?.defectCount ?? null
    }
  })
}

export function missingDefectCount(item) {
  return item.method === ItemMethod.QUALITATIVE && (item.defectCount == null || item.defectCount === '')
}

/** 每个定量项目最多录入的实测值个数（与后端 InspectionItemRequest.MAX_MEASURED 一致） */
export const MAX_MEASURED = 200

/** 按件计数的样本数（与后端 QmsPlanService.sampleCount 一致）：带小数时按整件向下取，不足一件的按一件 */
export function sampleCount(sampleQty) {
  const n = Number(sampleQty)
  return n > 0 ? Math.max(1, Math.floor(n)) : 0
}

/** 固定抽样的允收数上限：至少有一件可判退，含定量项目时还须能在实测值录满后判退 */
export function maxAcceptQty(fixedQty, items) {
  const max = Math.max(0, Math.min(2147483646, sampleCount(fixedQty) - 1))
  return items.some(i => i.method === ItemMethod.QUANTITATIVE) ? Math.min(max, MAX_MEASURED - 1) : max
}

/** 保留原始输入，避免小数被控件四舍五入成 0。数量上限同时受抽样数及后端整数字段限制。 */
export function invalidDefectCount(item, sampleQty) {
  if (item.method !== ItemMethod.QUALITATIVE || missingDefectCount(item)) return false
  return !/^\d+$/.test(String(item.defectCount)) || Number(item.defectCount) > Math.min(sampleCount(sampleQty), 2147483647)
}
