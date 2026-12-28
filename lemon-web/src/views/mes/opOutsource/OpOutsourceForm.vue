<template>
  <FormDrawer :drawer="drawer" :create-title="$t('mes.opOutsource.add')" :edit-title="$t('mes.opOutsource.edit')" page>
    <a-form ref="formRef" :model="form" :rules="rules" layout="vertical">
      <a-row :gutter="16">
        <a-col :xs="24" :sm="8">
          <a-form-item :label="$t('mes.opOutsource.processor')" name="supplierId">
            <PartnerSelect v-model:value="form.supplierId" type="supplier" :label="form.supplierName" />
          </a-form-item>
        </a-col>
        <a-col :xs="12" :sm="4">
          <a-form-item :label="$t('mes.opOutsource.orderDate')" name="orderDate"><a-date-picker v-model:value="form.orderDate" value-format="YYYY-MM-DD" class="full" /></a-form-item>
        </a-col>
        <a-col :xs="12" :sm="4">
          <a-form-item :label="$t('mes.opOutsource.dueDate')" name="dueDate"><a-date-picker v-model:value="form.dueDate" value-format="YYYY-MM-DD" class="full" /></a-form-item>
        </a-col>
        <a-col :xs="24" :sm="8">
          <a-form-item :label="$t('common.field.remark')" name="remark"><a-input v-model:value="form.remark" :maxlength="255" /></a-form-item>
        </a-col>
      </a-row>
      <div class="items-head">
        <span class="section-title">{{ $t('mes.opOutsource.items') }}</span>
        <a-button type="primary" ghost size="small" :disabled="!form.supplierId" @click="openPicker"><template #icon><PlusOutlined /></template>{{ $t('mes.opOutsource.pickOps') }}</a-button>
      </div>
      <a-table row-key="opId" size="small" :columns="columns" :data-source="form.items" :pagination="false" :scroll="{ x: 1080 }" :locale="{ emptyText: $t('mes.opOutsource.pickTip') }">
        <template #bodyCell="{ column, record, index }">
          <template v-if="column.key === 'op'">{{ record.opSeq }} {{ record.opName }}</template>
          <template v-else-if="column.key === 'material'">{{ record.materialCode }} {{ record.materialName }}</template>
          <template v-else-if="column.key === 'qty'"><a-input-number v-model:value="record.qty" :min="0" class="full" /></template>
          <template v-else-if="column.key === 'price'"><a-input-number v-model:value="record.price" :min="0" :precision="4" class="full" /></template>
          <template v-else-if="column.key === 'taxRate'"><a-input-number v-model:value="record.taxRate" :min="0" :max="100" addon-after="%" :placeholder="$t('mes.opOutsource.defaultRate')" class="full" /></template>
          <template v-else-if="column.key === 'amount'">{{ money(amountOf(record)) }}</template>
          <template v-else-if="column.key === 'action'"><a-button type="link" danger size="small" :aria-label="$t('common.action.delete')" @click="form.items.splice(index, 1)"><DeleteOutlined /></a-button></template>
        </template>
      </a-table>
      <div class="total">{{ $t('mes.opOutsource.total', { amount: money(total) }) }}</div>
    </a-form>

    <a-modal v-model:open="pickerOpen" :title="$t('mes.opOutsource.pickOps')" width="min(1000px, 100vw)" destroy-on-close @ok="onPick">
      <div class="picker-head">
        <a-input-search v-model:value="keyword" :placeholder="$t('mes.opOutsource.pickPh')" allow-clear class="picker-search" @search="loadCandidates" />
        <a-checkbox v-model:checked="all" @change="loadCandidates">{{ $t('mes.opOutsource.allOps') }}</a-checkbox>
      </div>
      <a-table
        row-key="opId"
        size="small"
        :columns="pickColumns"
        :data-source="candidates"
        :loading="loadingOps"
        :pagination="false"
        :scroll="{ y: 400 }"
        :row-selection="{ selectedRowKeys: picked, onChange: (keys) => (picked = keys), getCheckboxProps: (r) => ({ disabled: form.items.some((i) => i.opId === r.opId) }) }"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'op'">{{ record.opSeq }} {{ record.opName }}</template>
          <template v-else-if="column.key === 'material'">{{ record.materialCode }} {{ record.materialName }}</template>
          <template v-else-if="['qty', 'readyQty'].includes(column.key)">{{ formatQty(record[column.key]) }} {{ record.unit }}</template>
        </template>
      </a-table>
    </a-modal>
  </FormDrawer>
</template>

<script setup>
import { computed, ref } from 'vue'
import { message } from 'ant-design-vue'
import dayjs from 'dayjs'
import { DeleteOutlined, PlusOutlined } from '@ant-design/icons-vue'
import { useI18n } from 'vue-i18n'
import FormDrawer from '@/components/FormDrawer.vue'
import PartnerSelect from '@/components/scm/PartnerSelect.vue'
import { formatQty, today } from '@/components/wms/wms'
import { addOpOutsource, getOpOutsource, opOutsourceCandidates, updateOpOutsource } from '@/api/mes/opOutsource'
import { useFormDrawer } from '@/composables/useFormDrawer'
import { money, round2 } from '@/utils/number'

/** 工序委外单表单。通过 ref 调用 openCreate() / openEdit(record)，保存后触发 success */
const emit = defineEmits(['success'])
const { t } = useI18n()

const rules = {
  supplierId: [{ required: true, message: t('mes.opOutsource.processorRequired') }],
  orderDate: [{ required: true, message: t('mes.opOutsource.orderDateRequired') }]
}
const drawer = useFormDrawer({
  emptyForm: () => ({ id: undefined, supplierId: undefined, supplierName: undefined, orderDate: today(), dueDate: undefined, remark: '', items: [] }),
  fetch: async (record) => {
    const d = await getOpOutsource(record.id)
    return { ...d, remark: d.remark || '', items: d.items.map((i) => ({ ...i, qty: Number(i.qty), price: Number(i.price), taxRate: Number(i.taxRate) })) }
  },
  beforeSubmit: () => {
    if (form.value.items.length && form.value.items.every((i) => Number(i.qty) > 0 && i.price != null)) return true
    message.warning(t('mes.opOutsource.itemsRequired'))
    return false
  },
  create: addOpOutsource,
  update: updateOpOutsource,
  toPayload: (f) => ({
    supplierId: f.supplierId,
    orderDate: f.orderDate,
    dueDate: f.dueDate || null,
    remark: f.remark || null,
    items: f.items.map((i) => ({ opId: i.opId, qty: i.qty, price: i.price, taxRate: i.taxRate ?? null, remark: i.remark || null }))
  }),
  onSuccess: () => emit('success')
})
const { formRef, form } = drawer

const amountOf = (i) => round2(Number(i.qty || 0) * Number(i.price || 0))
const total = computed(() => round2(form.value.items.reduce((s, i) => s + amountOf(i), 0)))
const columns = [
  { title: t('mes.inspection.wo'), dataIndex: 'woNo', width: 150 },
  { title: t('mes.wo.op'), key: 'op', width: 130 },
  { title: t('mes.wo.product'), key: 'material', width: 220 },
  { title: t('mes.opOutsource.qty'), key: 'qty', width: 120 },
  { title: t('mes.opOutsource.price'), key: 'price', width: 130 },
  { title: t('mes.opOutsource.taxRate'), key: 'taxRate', width: 130 },
  { title: t('mes.opOutsource.amount'), key: 'amount', width: 120, align: 'right' },
  { title: '', key: 'action', width: 50 }
]

// ---------------------------------------------------------------- 选择工序
const pickerOpen = ref(false)
const loadingOps = ref(false)
const candidates = ref([])
const picked = ref([])
const keyword = ref('')
const all = ref(false)
const pickColumns = [
  { title: t('mes.inspection.wo'), dataIndex: 'woNo', width: 150 },
  { title: t('mes.wo.op'), key: 'op', width: 130 },
  { title: t('mes.wo.product'), key: 'material' },
  { title: t('mes.opOutsource.canArrange'), key: 'qty', width: 120, align: 'right' },
  { title: t('mes.opOutsource.ready'), key: 'readyQty', width: 120, align: 'right' },
  { title: t('mes.wo.planEndCol'), dataIndex: 'planEnd', width: 110 }
]
function openPicker() {
  keyword.value = ''
  picked.value = []
  pickerOpen.value = true
  loadCandidates()
}
async function loadCandidates() {
  loadingOps.value = true
  try {
    candidates.value = await opOutsourceCandidates({ supplierId: form.value.supplierId, keyword: keyword.value || undefined, all: all.value, excludeOrderId: form.value.id })
  } finally {
    loadingOps.value = false
  }
}
function onPick() {
  const rows = candidates.value.filter((c) => picked.value.includes(c.opId) && !form.value.items.some((i) => i.opId === c.opId))
  // 单价取工艺路线的默认值（默认加工商与所选一致时）
  form.value.items.push(...rows.map((c) => ({ ...c, qty: Number(c.qty), price: c.price != null && (!c.supplierId || c.supplierId === form.value.supplierId) ? Number(c.price) : undefined, taxRate: undefined })))
  const days = Math.max(0, ...rows.map((c) => c.outsourceDays || 0))
  if (!form.value.dueDate && days) form.value.dueDate = dayjs(form.value.orderDate).add(days, 'day').format('YYYY-MM-DD')
  pickerOpen.value = false
}

defineExpose({ openCreate: () => drawer.openCreate(), openEdit: (r) => drawer.openEdit(r) })
</script>

<style scoped>
.full {
  width: 100%;
}
.items-head,
.picker-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}
.section-title {
  font-weight: 600;
}
.picker-search {
  width: 300px;
}
.total {
  margin-top: 8px;
  text-align: right;
}
</style>
