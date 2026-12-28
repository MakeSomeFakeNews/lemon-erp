<template>
  <a-modal v-model:open="open" :title="sending ? $t('mes.opOutsource.sendTitle', { no: order?.orderNo || '' }) : $t('mes.opOutsource.receiveTitle', { no: order?.orderNo || '' })" :confirm-loading="saving" width="min(1000px, 100vw)" @ok="submit">
    <a-alert type="info" show-icon class="block" :message="sending ? $t('mes.opOutsource.sendTip') : $t('mes.opOutsource.receiveTip')" />
    <a-form layout="inline" class="block">
      <a-form-item :label="$t('mes.wo.bizDate')" required><a-date-picker v-model:value="bizDate" value-format="YYYY-MM-DD" /></a-form-item>
      <a-form-item :label="$t('common.field.remark')"><a-input v-model:value="remark" :maxlength="255" /></a-form-item>
    </a-form>
    <a-table row-key="id" size="small" :columns="columns" :data-source="rows" :pagination="false" :scroll="{ x: 860 }">
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'op'">
          {{ record.woNo }}
          <div class="sub-text">{{ record.opSeq }} {{ record.opName }}</div>
        </template>
        <template v-else-if="column.key === 'material'">{{ record.materialCode }} {{ record.materialName }}</template>
        <template v-else-if="column.key === 'limit'">{{ formatQty(limitOf(record)) }} {{ record.unit }}</template>
        <template v-else-if="column.key === 'qty'">
          <a-input-number v-model:value="record.moveQty" :min="0" class="full" />
          <div v-if="!sending && record.outsourceQc === 1" class="sub-text">{{ $t('mes.opOutsource.qcTip') }}</div>
        </template>
        <template v-else-if="column.key === 'scrapQty'"><a-input-number v-model:value="record.moveScrap" :min="0" class="full" /></template>
        <template v-else-if="column.key === 'returnedQty'"><a-input-number v-model:value="record.moveReturned" :min="0" class="full" /></template>
      </template>
    </a-table>
  </a-modal>
</template>

<script setup>
import { computed, ref } from 'vue'
import { message } from 'ant-design-vue'
import { useI18n } from 'vue-i18n'
import { formatQty, today } from '@/components/wms/wms'
import { receiveOpOutsource, sendOpOutsource } from '@/api/mes/opOutsource'

/** 工序委外的发出、收回。通过 ref 调用 open(委外单详情, 'send' | 'receive')，成功触发 success */
const emit = defineEmits(['success'])
const { t } = useI18n()

const open = ref(false)
const saving = ref(false)
const order = ref()
const kind = ref('send')
const bizDate = ref()
const remark = ref('')
const rows = ref([])
const sending = computed(() => kind.value === 'send')
const limitOf = (r) => Number(sending.value ? r.sendableQty : r.atSupplierQty) || 0

const columns = computed(() => [
  { title: t('mes.opOutsource.woOp'), key: 'op', width: 160 },
  { title: t('mes.wo.product'), key: 'material' },
  { title: sending.value ? t('mes.opOutsource.ready') : t('mes.opOutsource.atSupplierQty'), key: 'limit', width: 120, align: 'right' },
  { title: sending.value ? t('mes.opOutsource.sendQty') : t('mes.opOutsource.goodQty'), key: 'qty', width: 130 },
  ...(sending.value ? [] : [
    { title: t('mes.opOutsource.scrapQty'), key: 'scrapQty', width: 120 },
    { title: t('mes.opOutsource.returnedQty'), key: 'returnedQty', width: 120 }
  ])
])

function show(detail, k) {
  order.value = detail
  kind.value = k
  bizDate.value = today()
  remark.value = ''
  // 默认全部：发出上道工序已完成的，收回在加工商处的
  rows.value = detail.items.filter((i) => limitOf(i) > 0).map((i) => ({ ...i, moveQty: limitOf(i), moveScrap: 0, moveReturned: 0 }))
  if (!rows.value.length) return message.warning(sending.value ? t('mes.opOutsource.nothingToSend') : t('mes.opOutsource.nothingToReceive'))
  open.value = true
}

async function submit() {
  const items = rows.value
    .map((r) => ({ itemId: r.id, qty: r.moveQty || 0, scrapQty: sending.value ? 0 : r.moveScrap || 0, returnedQty: sending.value ? 0 : r.moveReturned || 0 }))
    .filter((i) => i.qty + i.scrapQty + i.returnedQty > 0)
  if (!bizDate.value || !items.length) return message.warning(t('mes.wo.qtyRequired'))
  saving.value = true
  try {
    const no = await (sending.value ? sendOpOutsource : receiveOpOutsource)(order.value.id, { bizDate: bizDate.value, remark: remark.value || null, items })
    message.success(sending.value ? t('mes.opOutsource.sent', { no }) : t('mes.opOutsource.received', { no }))
    open.value = false
    emit('success')
  } finally {
    saving.value = false
  }
}

defineExpose({ open: show })
</script>

<style scoped>
.block {
  margin-bottom: 12px;
}
.full {
  width: 100%;
}
.sub-text {
  color: var(--app-text-3);
  font-size: 12px;
}
</style>
