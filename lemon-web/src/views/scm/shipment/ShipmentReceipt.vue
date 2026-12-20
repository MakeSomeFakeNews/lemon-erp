<template>
  <a-button v-if="available" type="primary" :loading="opening" @click="open">
    {{ conf.newTitle }}
  </a-button>
  <SettlementForm v-if="available" ref="form" kind="receipt" :conf="conf" @saved="refresh" />
</template>

<script setup>
import { onMounted, ref } from 'vue'
import { message } from 'ant-design-vue'
import { shipmentReceivables } from '@/api/fin'
import SettlementForm from '@/components/fin/SettlementForm.vue'
import { settlementConf } from '@/components/fin/settlementConf'
import { t } from '@/locales'

const props = defineProps({ shipment: { type: Object, required: true } })
const conf = settlementConf('receipt')
const form = ref()
const available = ref(false)
const opening = ref(false)

async function refresh() {
  const bills = await shipmentReceivables(props.shipment.id)
  available.value = bills.length > 0
  return bills
}
onMounted(refresh)

async function open() {
  opening.value = true
  try {
    // 用户停留在详情期间可能已由他人收款，打开前重新取未核销余额。
    const bills = await refresh()
    if (!bills.length) return message.info(t('fin.settlementPage.noBills'))
    await form.value?.open({ partnerId: props.shipment.customerId, partnerName: props.shipment.customerName, shipmentBills: bills })
  } finally {
    opening.value = false
  }
}
</script>
