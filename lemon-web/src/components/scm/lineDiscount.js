import { nz, round2, round4 } from '@/utils/number'

/**
 * 明细行折扣（issue #160），与后端 LineDiscounts 的规则一致（含税、单据币种）：
 * - 单价为折前单价；折扣率（%，如 10 表示优惠 10%）或折扣额（本行合计）二选一，后录入的为准（discountBy）；
 * - 折扣率：折后单价 = round4(单价 × (100 − 折扣率) / 100)；折扣额：折后单价 = round4((round2(数量 × 单价) − 折扣额) / 数量)；
 * - 行金额 = round2(数量 × 折后单价)，实际折扣额 = 折前金额 − 行金额。
 * 改折后单价、金额时按差额反算折扣额。行折扣在促销、整单优惠之前。
 *
 * 表单行字段：订单表单为 unitQty / unitPrice（录入单位）、unitRatio（1 录入单位 = ratio 基本单位）；出入库直接开单为 qty / price
 * （基本单位）；另有 discountBy（'rate' | 'amount'）、discountRate、discountAmount
 */

const byUnit = (row) => 'unitQty' in row
const qtyKey = (row) => (byUnit(row) ? 'unitQty' : 'qty')
const priceKey = (row) => (byUnit(row) ? 'unitPrice' : 'price')

/** 录入单位的换算率（出入库直接开单按基本单位录入，为 1） */
export const unitRatioOf = (row) => (byUnit(row) && row.unitName ? Number(row.unitRatio) || 1 : 1)
const ratioOf = unitRatioOf

/**
 * 计算本行：qty / price 为基本单位，netPrice 为基本单位的折后单价
 *
 * @returns {{ qty: number, price: number|null, gross: number, netPrice: number|null, amount: number, discount: number, rate: number|null }}
 */
export function lineCalc(row) {
  const ratio = ratioOf(row)
  const qty = row[qtyKey(row)] == null ? 0 : round4(Number(row[qtyKey(row)]) * ratio)
  const price = row[priceKey(row)] == null ? null : round4(Number(row[priceKey(row)]) / ratio)
  if (price == null) return { qty, price, gross: 0, netPrice: null, amount: 0, discount: 0, rate: null }
  const gross = round2(qty * price)
  let net = price
  const rate = nz(row.discountRate)
  const off = nz(row.discountAmount)
  if (row.discountBy === 'rate' && rate > 0) {
    net = round4((price * (100 - rate)) / 100)
  } else if (row.discountBy === 'amount' && off > 0 && qty > 0) {
    net = round4((gross - off) / qty)
  }
  const amount = round2(qty * net)
  const discount = Math.max(round2(gross - amount), 0)
  const shownRate = row.discountBy === 'rate' && rate > 0 ? rate : gross > 0 && discount > 0 ? round2((discount * 100) / gross) : null
  return { qty, price, gross, netPrice: net, amount, discount, rate: shownRate }
}

/** 录入折扣率 */
export function setDiscountRate(row, v) {
  row.discountBy = 'rate'
  row.discountRate = v == null || v === '' ? null : Number(v)
  row.discountAmount = null
}

/** 录入折扣额 */
export function setDiscountAmount(row, v) {
  row.discountBy = 'amount'
  row.discountAmount = v == null || v === '' ? null : Number(v)
  row.discountRate = null
}

/** 改折后单价（录入单位）：按差额反算折扣额；高于单价时视为改单价、不打折 */
export function setNetPrice(row, unitNet) {
  if (unitNet == null) return
  const c = lineCalc(row)
  if (c.price == null || Number(unitNet) >= Number(row[priceKey(row)])) {
    row[priceKey(row)] = Number(unitNet)
    clearDiscount(row)
    return
  }
  setDiscountAmount(row, round2(c.gross - round2(c.qty * round4(Number(unitNet) / ratioOf(row)))))
}

/** 改行金额：不超过折前金额时反算折扣额，超过时按 金额 / 数量 改单价（不打折） */
export function setLineAmount(row, v) {
  if (v == null) return
  const c = lineCalc(row)
  if (c.price == null || c.qty <= 0) return
  if (Number(v) >= c.gross) {
    row[priceKey(row)] = round4((Number(v) / c.qty) * ratioOf(row))
    clearDiscount(row)
    return
  }
  setDiscountAmount(row, round2(c.gross - Number(v)))
}

export function clearDiscount(row) {
  row.discountBy = undefined
  row.discountRate = null
  row.discountAmount = null
}

/** 保存的请求字段：只传后录入的一项（为 0 时不传） */
export function discountPayload(row) {
  if (row.discountBy === 'rate' && nz(row.discountRate) > 0) return { discountRate: Number(row.discountRate), discountAmount: null }
  if (row.discountBy === 'amount' && nz(row.discountAmount) > 0) return { discountRate: null, discountAmount: Number(row.discountAmount) }
  return { discountRate: null, discountAmount: null }
}

/**
 * 已保存的明细转为表单的折扣字段：草稿保存的是录入值（preferRate，有折扣率按折扣率）；订单行同时有折扣率和折扣额，
 * 按折扣率计算能得到相同折扣额的视为按折扣率录入（之后改数量时折扣率不变），否则按折扣额
 *
 * @param item  明细：discountRate、discountAmount，订单行还有 qty、origPrice（基本单位）
 */
export function discountFields(item, { preferRate = false } = {}) {
  const rate = nz(item.discountRate)
  if (rate > 0 && preferRate) return { discountBy: 'rate', discountRate: rate, discountAmount: null }
  if (rate > 0 && item.qty != null && item.origPrice != null) {
    const qty = Number(item.qty)
    const price = Number(item.origPrice)
    const off = round2(round2(qty * price) - round2(qty * round4((price * (100 - rate)) / 100)))
    if (Math.abs(off - nz(item.discountAmount)) < 0.005) return { discountBy: 'rate', discountRate: rate, discountAmount: null }
  }
  if (nz(item.discountAmount) > 0) return { discountBy: 'amount', discountRate: null, discountAmount: Number(item.discountAmount) }
  return { discountBy: undefined, discountRate: null, discountAmount: null }
}

/** 行重量（千克）：基本单位数量 × 单位重量 */
export const lineWeight = (row) => (Number(row.unitWeight) > 0 ? round4(lineCalc(row).qty * Number(row.unitWeight)) : 0)

/** 重量显示：千克，最多 3 位小数 */
export const formatWeight = (kg) => `${Math.round(nz(kg) * 1000) / 1000} kg`
