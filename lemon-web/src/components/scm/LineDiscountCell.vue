<template>
  <div class="line-discount">
    <a-input-number
      :value="calc.rate"
      :min="0"
      :max="100"
      :precision="2"
      :disabled="disabled"
      :placeholder="$t('scm.lineDiscount.rate')"
      addon-after="%"
      class="full"
      @update:value="(v) => setDiscountRate(row, v)"
    />
    <a-input-number
      :value="calc.discount || (row.discountBy === 'amount' ? row.discountAmount : null)"
      :min="0"
      :precision="2"
      :prefix="symbol"
      :disabled="disabled"
      :placeholder="$t('scm.lineDiscount.amount')"
      class="full amount"
      @update:value="(v) => setDiscountAmount(row, v)"
    />
  </div>
</template>

<script setup>
import { baseMoney } from '@/utils/baseCurrency'
import { computed } from 'vue'
import { lineCalc, setDiscountAmount, setDiscountRate } from './lineDiscount'

/**
 * 明细行的折扣输入（issue #160）：折扣率（%）、折扣额（本行合计，单据币种），改一项另一项按 lineDiscount.js 反算显示。
 * 直接修改传入的表单行（row.discountBy / discountRate / discountAmount）
 */
const props = defineProps({
  row: { type: Object, required: true },
  symbol: { type: String, default: () => baseMoney.symbol },
  disabled: Boolean
})

const calc = computed(() => lineCalc(props.row))
</script>

<style scoped>
.full {
  width: 100%;
}
.amount {
  margin-top: 4px;
}
</style>
