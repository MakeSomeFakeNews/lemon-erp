<template>
  <a-drawer v-model:open="open" :title="$t('scm.docNote.customerTitle', { name: title })" width="min(880px, 100vw)" destroy-on-close>
    <CustomerIssues v-if="customerId" :customer-id="customerId" />
  </a-drawer>
</template>

<script setup>
import { ref } from 'vue'
import CustomerIssues from './CustomerIssues.vue'

/** 往来单位客户列表中的「待处理事项」：open(客户) */
const open = ref(false)
const customerId = ref(null)
const title = ref('')

function show(customer) {
  customerId.value = customer.id
  title.value = customer.code ? `${customer.code} ${customer.name}` : customer.name
  open.value = true
}

defineExpose({ open: show })
</script>
