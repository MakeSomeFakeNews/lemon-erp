<template>
  <a-input-search ref="input" v-model:value="code" allow-clear :loading="busy" :placeholder="t('fin.pos.scan')"
                  class="scan" :enter-button="t('fin.pos.add')" @search="scan" />
</template>

<script setup>
import { ref } from 'vue'
import { message } from 'ant-design-vue'
import { materialByBarcode } from '@/api/wms/material'
import { t } from '@/locales'

const props = defineProps({ form: Object, editor: Object })
const busy = ref(false)
const input = ref()
const code = ref('')
async function scan(value) {
  const key = value.trim()
  if (!key || busy.value || !props.editor) return
  busy.value = true
  try {
    const res = await materialByBarcode(key)
    if (!res?.material) return message.warning(t('wms.select.materialNotFound', { code: key }))
    const m = res.material
    const items = props.form.items
    let row = items.find((r) => !r.gift && r.materialId === m.id && !r.batchNo && !r.serialNos && !r.warehouseId)
    if (!row) {
      if (items.length === 1 && !items[0].materialId && !items[0].qty) items.pop()
      row = props.editor.appendImport(m)
    }
    row.qty = Number(row.qty || 0) + Number(res.ratio || 1)
    code.value = ''
    await props.editor.fillPrices([row])
  } finally {
    busy.value = false
    input.value?.focus()
  }
}
</script>

<style scoped>
.scan { max-width: 520px; margin-bottom: 14px; }
</style>
