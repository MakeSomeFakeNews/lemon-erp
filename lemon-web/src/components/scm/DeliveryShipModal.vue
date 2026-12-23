<template>
  <a-modal v-model:open="visible" :title="$t('scm.delivery.ship')" :width="960" :confirm-loading="shipping" destroy-on-close @ok="submit">
    <p>{{ $t('scm.delivery.shipTip') }}</p>
    <a-form ref="formRef" :model="form" layout="vertical">
      <a-form-item :label="$t('scm.delivery.bizDate')" name="bizDate" :rules="[{ required: true, message: $t('scm.delivery.selectBizDate') }]">
        <a-date-picker v-model:value="form.bizDate" value-format="YYYY-MM-DD" />
      </a-form-item>
      <TradeFreight kind="salesOut" :form="form" />
    </a-form>
  </a-modal>
</template>

<script setup>
import { ref } from 'vue'
import { shipDelivery } from '@/api/scm/planning'
import { today } from '@/components/wms/wms'
import { freightForm, freightPayload } from './scm'
import TradeFreight from './TradeFreight.vue'

const emit = defineEmits(['shipped'])
const visible = ref(false)
const shipping = ref(false)
const formRef = ref()
const form = ref({})

function open(delivery) {
  form.value = { id: delivery.id, bizDate: today(), ...freightForm('salesOut', delivery) }
  visible.value = true
}

async function submit() {
  if (shipping.value) return
  shipping.value = true
  try {
    if (!(await formRef.value.validate().catch(() => false))) return
    const f = form.value
    const docId = await shipDelivery(f.id, f.bizDate, freightPayload('salesOut', f))
    visible.value = false
    emit('shipped', docId)
  } finally {
    shipping.value = false
  }
}

defineExpose({ open })
</script>
