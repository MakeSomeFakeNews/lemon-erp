<template>
  <a-modal v-model:open="openModal" :title="t('fin.pos.ticket')" :width="400" :ok-text="t('common.action.print')"
           :cancel-text="t('common.action.close')" @ok="print">
    <section v-if="ticket" ref="paper" class="receipt">
      <h3>{{ user.company?.name || user.tenantName || t('fin.pos.ticket') }}</h3>
      <p>{{ ticket.sale.docNo }} · {{ ticket.sale.bizDate }}</p>
      <p>{{ ticket.sale.partnerName }} · {{ ticket.sale.createByName }}</p>
      <hr />
      <div v-for="item in ticket.sale.items" :key="item.id">
        <span>{{ item.materialName }} × {{ qty(item.qty) }}</span>
        <b>{{ money(item.amount) }}</b>
      </div>
      <hr />
      <div><b>{{ t('fin.pos.paid') }}</b><b>{{ moneyWith(ticket.sale.currency, ticket.sale.totalAmount) }}</b></div>
      <div v-for="p in ticket.payments" :key="p.settleNo">
        <span>{{ findDict(dict.fin_settle_method, p.method)?.label || p.method }} · {{ p.settleNo }}</span>
        <b>{{ money(p.amount) }}</b>
      </div>
    </section>
  </a-modal>
</template>

<script setup>
import { ref } from 'vue'
import { posTicket } from '@/api/fin'
import { useUserStore } from '@/store/user'
import { t } from '@/locales'
import { useDict } from '@/composables/useDict'
import { findDict } from '@/utils/dict'
import { money, qty } from '@/utils/number'
import { moneyWith } from './currency'

const user = useUserStore()
const dict = useDict('fin_settle_method')
const ticket = ref()
const openModal = ref(false)
const paper = ref()
function show(data) {
  ticket.value = data
  openModal.value = true
}
async function open(id) {
  show(await posTicket(id))
}
function print() {
  const frame = document.createElement('iframe')
  frame.style.cssText = 'position:fixed;width:0;height:0;border:0'
  document.body.appendChild(frame)
  const doc = frame.contentDocument
  const style = doc.createElement('style')
  style.textContent = '@page { margin: 3mm } body { margin:0; max-width:72mm; font:12px monospace; overflow-wrap:anywhere } h3 { text-align:center } div { display:flex;justify-content:space-between;gap:6px;margin-top:6px }'
  doc.head.appendChild(style)
  doc.body.appendChild(paper.value.cloneNode(true))
  frame.contentWindow.onafterprint = () => frame.remove()
  frame.contentWindow.print()
  setTimeout(() => frame.remove(), 60000)
}
defineExpose({ show, open })
</script>

<style scoped>
.receipt { font-variant-numeric: tabular-nums; overflow-wrap: anywhere; }
.receipt h3 { text-align: center; }
.receipt div { display: flex; justify-content: space-between; gap: 10px; margin-top: 6px; }
</style>
