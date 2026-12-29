<template>
  <div>
    <!-- 引用订单 / 原单：明细按优惠前单价显示（不改单价），订单优惠在合计处整单扣减（退货即扣回原单的优惠），金额以保存后的单据为准；
         采购入库可按供应商实际给的优惠修改本单的订单优惠 -->
    <div v-if="form.items.length && (refDiscount > 0 || discountEditable || foreign)" class="ref-discount">
      <span>{{ $t('scm.wholeDiscount.total') }} <b>{{ ready ? baseMoney.symbol + formatMoney(totalAmount) : '—' }}</b></span>
      <span class="discount-cell">
        <a-tooltip :title="discountHint">
          <span class="dashed">{{ conf.returns ? $t('scm.wholeDiscount.returnShare') : $t('scm.wholeDiscount.orderShare') }}</span>
        </a-tooltip>
        <template v-if="discountEditable">
          <a-input-number
            :value="docDiscount"
            :min="0"
            :max="ready ? totalAmount : undefined"
            :precision="2"
            :prefix="'−' + baseMoney.symbol"
            size="small"
            class="discount-input"
            @update:value="(v) => (form.orderDiscount = v ?? 0)"
          />
          <a v-if="form.orderDiscount != null" class="reset-link" @click="form.orderDiscount = undefined">{{ $t('scm.wholeDiscount.orderDiscountReset') }}</a>
        </template>
        <b v-else>−{{ baseMoney.symbol }}{{ formatMoney(refDiscount) }}</b>
      </span>
      <span>{{ conf.returns ? $t('scm.wholeDiscount.refundAfter') : $t('scm.wholeDiscount.after') }} <b class="after">{{ ready ? baseMoney.symbol + formatMoney(netAmount) : '—' }}</b></span>
      <span v-if="ready && foreign" class="sub-text">
        {{ $t('scm.trade.originalCurrency') }} {{ fcText(first.currency, netAmountFc, first.exchangeRate) }}
      </span>
    </div>
    <div v-if="ready && discountChanged" class="discount-warn">{{ $t('scm.wholeDiscount.orderDiscountChanged', { amount: formatMoney(refDiscount) }) }}</div>
  </div>
</template>

<script setup>
import { baseMoney } from '@/utils/baseCurrency'
import { fcText, isForeign } from '@/components/fin/currency'
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import { TRADE_KINDS, formatMoney } from './scm'
import { round2 } from '@/utils/number'

/**
 * 引用订单 / 原单的出入库明细合计区：明细按优惠前单价显示，订单的整单优惠在合计处整单扣减（退货即扣回原单的优惠）；
 * 采购入库可按供应商实际给的优惠修改本单的订单优惠（form.orderDiscount，为空按订单）。从 TradeDocItems 拆出
 */
const props = defineProps({
  kind: { type: String, required: true },
  /** 表单：items（quote 为本次明细计价结果）、orderDiscount */
  form: { type: Object, required: true },
  /** 优惠前合计 */
  totalAmount: { type: Number, default: 0 },
  ready: Boolean
})
const { t } = useI18n()
const conf = computed(() => TRADE_KINDS[props.kind])

/** 手工优惠以本位币录入。两币金额均使用后端的逐行报价，不再二次扣减或折算 */
const first = computed(() => props.form.items[0]?.quote)
const foreign = computed(() => isForeign(first.value?.currency))
const netAmountFc = computed(() => round2(props.form.items.reduce((sum, i) => sum + Number(i.quote?.amountFc ?? 0), 0)))
const netAmount = computed(() => round2(props.form.items.reduce((sum, i) => sum + Number(i.quote?.amount ?? 0), 0)))
const refDiscount = computed(() => round2(props.form.items.reduce((sum, i) => sum + Number(i.quote?.defaultDiscountShare ?? 0), 0)))
/** 引用订单的采购入库可以修改本单的订单优惠（form.orderDiscount，为空按订单） */
const discountEditable = computed(() => props.kind === 'purchaseIn')
const docDiscount = computed(() => (discountEditable.value && props.form.orderDiscount != null ? Number(props.form.orderDiscount) : refDiscount.value))
const discountChanged = computed(() => discountEditable.value && props.form.orderDiscount != null && round2(props.form.orderDiscount) !== refDiscount.value)
const discountHint = computed(() =>
  conf.value.returns
    ? t('scm.wholeDiscount.returnShareHint')
    : t(props.kind === 'purchaseIn' ? 'scm.wholeDiscount.orderSharePurchaseHint' : 'scm.wholeDiscount.orderShareHint')
)
</script>

<style scoped>
.ref-discount {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 8px 24px;
  margin-top: 12px;
}
.ref-discount .dashed {
  border-bottom: 1px dashed var(--app-text-3);
  cursor: help;
}
.discount-cell {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}
.discount-input {
  width: 140px;
}
.reset-link {
  font-size: 12px;
}
.discount-warn {
  margin-top: 4px;
  text-align: right;
  color: var(--ant-color-warning, #faad14);
  font-size: 12px;
}
.ref-discount .after {
  font-size: 16px;
  color: var(--ant-color-primary, #1677ff);
}
</style>
