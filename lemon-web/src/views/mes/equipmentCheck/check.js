import { CheckMethod } from '@/constants/enums'

const num = (v) => (v == null ? '' : String(Number(v)))

/** 判断标准的说明：数值项目带上下限，如「0.4 ~ 0.6 MPa」 */
export function standardText(i, t) {
  if (i.method !== CheckMethod.NUMBER) return i.standard || ''
  const [lo, hi, unit] = [num(i.lowerLimit), num(i.upperLimit), i.unit ? ` ${i.unit}` : '']
  const range = lo && hi ? `${lo} ~ ${hi}${unit}` : lo ? t('mes.eqCheck.atLeast', { v: lo + unit }) : t('mes.eqCheck.atMost', { v: hi + unit })
  return [range, i.standard].filter(Boolean).join(' · ')
}

/** 填写的结果是否异常（与后端判断一致：超出上下限为异常，等于上下限为正常），没有填写为 false */
export function abnormalOf(i, v) {
  if (i.method !== CheckMethod.NUMBER) return v?.abnormal === true
  if (v?.value == null) return false
  return (i.lowerLimit != null && Number(v.value) < Number(i.lowerLimit)) || (i.upperLimit != null && Number(v.value) > Number(i.upperLimit))
}
