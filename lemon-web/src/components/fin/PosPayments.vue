<template>
  <section class="register">
    <div class="register-head">
      <strong>{{ t('fin.pos.due') }} {{ moneyWith(null, due) }}</strong>
      <span>{{ t('fin.pos.balance') }} {{ moneyWith(null, remaining) }}</span>
      <a-button size="small" :disabled="rows.length >= 10" @click="split">{{ t('fin.pos.split') }}</a-button>
    </div>
    <div v-for="row in rows" :key="row.key" class="tender">
      <CashAccountSelect v-model:value="row.accountId" @select="(a) => row.method = accountMethod(a, methods)" />
      <a-select v-model:value="row.method" :options="methods" :placeholder="t('fin.settlementPage.methodRequired')" />
      <a-input-number v-model:value="row.amount" :min="0" :precision="2" :disabled="rows.length === 1" />
      <a-button v-if="rows.length > 1" type="link" danger @click="remove(row)">{{ t('common.action.delete') }}</a-button>
    </div>
    <div class="sub-text">{{ t('fin.pos.offline') }}</div>
  </section>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { Modal, message } from 'ant-design-vue'
import { t } from '@/locales'
import { moneyWith } from './currency'
import CashAccountSelect from './CashAccountSelect.vue'
import { accountMethod } from './settlementMethod'
import { posCheckout } from '@/api/fin'
import { useDict } from '@/composables/useDict'
import { SETTLE_METHOD_NOTE } from '@/utils/constants'
import { toOptions } from '@/utils/dict'
import { round2 } from '@/utils/number'

const props = defineProps({ due: Number })
const dict = useDict('fin_settle_method')
const methods = computed(() => toOptions(dict.fin_settle_method).filter((m) => m.value !== SETTLE_METHOD_NOTE))
const checkoutKey = Array.from(crypto.getRandomValues(new Uint8Array(16)), (x) => x.toString(16).padStart(2, '0')).join('')
let seq = 0
const rows = ref([{ key: ++seq, amount: 0 }])
const remaining = computed(() => round2(props.due - rows.value.reduce((s, p) => s + Number(p.amount || 0), 0)))
watch(() => props.due, (v) => {
  if (rows.value.length === 1) rows.value[0].amount = v
}, { immediate: true })
function split() {
  if (rows.value.length === 1) rows.value[0].amount = 0
  rows.value.push({ key: ++seq, amount: Math.max(remaining.value, 0) })
}
function remove(row) {
  rows.value.splice(rows.value.indexOf(row), 1)
  if (rows.value.length === 1) rows.value[0].amount = props.due
}

function confirm() {
  if (props.due <= 0 || remaining.value || rows.value.some((r) => !r.accountId || !r.method || !(r.amount > 0))) {
    message.warning(t('fin.pos.invalid'))
    return false
  }
  return new Promise((resolve) => Modal.confirm({
    title: t('fin.pos.confirm', { amount: moneyWith(null, props.due) }),
    content: t('fin.pos.offline'),
    onOk: () => resolve(true),
    onCancel: () => resolve(false)
  }))
}
function pay(sale) {
  const payments = rows.value.map(({ accountId, method, amount }) => ({ accountId, method, amount }))
  return posCheckout({ checkoutKey, sale, payments })
}
defineExpose({ confirm, pay })
</script>

<style scoped>
.register { margin: 16px 0; padding: 16px; background: var(--app-bg); border-radius: 8px; }
.register-head { display: flex; flex-wrap: wrap; align-items: baseline; gap: 16px; }
.register-head strong { font-size: 20px; }
.tender { display: grid; grid-template-columns: minmax(0,2fr) minmax(0,2fr) minmax(110px,1fr) auto; gap: 8px; margin: 12px 0; }
.tender .ant-input-number { width: 100%; }
@media (max-width: 650px) { .tender { grid-template-columns: repeat(2, minmax(0,1fr)); } }
</style>
