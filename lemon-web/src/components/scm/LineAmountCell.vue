<template>
  <div>
    <a-input-number
      :value="unitNet"
      :min="0"
      :precision="4"
      :prefix="symbol"
      :disabled="disabled || calc.price == null"
      :title="$t('scm.lineDiscount.netPrice')"
      :placeholder="$t('scm.lineDiscount.netPrice')"
      class="full"
      @change="(v) => setNetPrice(row, v)"
    />
    <a-input-number
      :value="calc.price == null ? null : calc.amount"
      :min="0"
      :precision="2"
      :prefix="symbol"
      :disabled="disabled || calc.price == null || !calc.qty"
      :title="$t('scm.lineDiscount.lineAmount')"
      class="full amount"
      @change="(v) => setLineAmount(row, v)"
    />
    <div class="sub-text">{{ $t('scm.orderForm.taxValue', { amount: money(lineTax(calc.amount, row.taxRate)) }) }}</div>
  </div>
</template>

<script setup>
import { baseMoney } from '@/utils/baseCurrency'
import { computed } from 'vue'
import { money, round4 } from '@/utils/number'
import { lineCalc, setLineAmount, setNetPrice, unitRatioOf } from './lineDiscount'
import { lineTax } from './scm'

/**
 * 明细行的折后单价（录入单位）与金额（issue #160）：改折后单价或金额时按差额反算折扣额（超过折前时改单价、不打折）。
 * disabled 用于没有「修改销售折扣」权限等情况
 */
const props = defineProps({
  row: { type: Object, required: true },
  symbol: { type: String, default: () => baseMoney.symbol },
  disabled: Boolean
})

const calc = computed(() => lineCalc(props.row))
const unitNet = computed(() => {
  if (calc.value.netPrice == null) return null
  return round4(calc.value.netPrice * unitRatioOf(props.row))
})
</script>

<style scoped>
.full {
  width: 100%;
}
.amount {
  margin-top: 4px;
}
.sub-text {
  color: var(--app-text-3);
  font-size: 12px;
}
</style>
