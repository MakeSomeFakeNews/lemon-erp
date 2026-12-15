import { ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { checkSalesPrices } from '@/api/scm/pricing'
import { PriceControlMode } from '@/constants/enums'

/**
 * 销售价格管控的页面提示（issue #160）：明细变化后（防抖）请求后端检查低于最低售价、低于成本价，
 * 按行给出提示文字（控制方式为禁止保存 / 需审批时注明，有豁免权限时注明不受限制）。只是提示，保存时后端会再校验
 *
 * @param source 返回检查明细的函数（[{ materialId, qty, price（行折扣后、本位币、基本单位的含税单价）, taxRate }]），
 *               不需要检查时返回 null（如采购、表单未打开）
 */
export function useSalesPriceCheck(source) {
  const { t } = useI18n()
  const rows = ref([])
  let timer
  let seq = 0
  watch(
    () => {
      const list = source()
      return list ? JSON.stringify(list.map((l) => [l.materialId, l.qty, l.price, l.taxRate])) : null
    },
    (key) => {
      clearTimeout(timer)
      if (!key) {
        rows.value = []
        return
      }
      timer = setTimeout(async () => {
        const lines = source() || []
        const items = lines.map((l) => (l.materialId && l.price != null ? l : { materialId: null }))
        if (!items.some((l) => l.materialId)) {
          rows.value = []
          return
        }
        const current = ++seq
        const res = await checkSalesPrices(items).catch(() => [])
        if (current === seq) rows.value = res || []
      }, 500)
    },
    { immediate: true }
  )

  /** 第 index 行的提示，没有时为空串 */
  function message(index) {
    return rows.value
      .filter((r) => r.index === index)
      .map((r) => {
        if (r.exempt) return t('scm.priceCheck.exempt', { text: r.message })
        if (r.mode === PriceControlMode.BLOCK) return t('scm.priceCheck.block', { text: r.message })
        if (r.mode === PriceControlMode.APPROVE) return t('scm.priceCheck.approve', { text: r.message })
        return r.message
      })
      .join(t('scm.priceCheck.separator'))
  }

  return { rows, message }
}
