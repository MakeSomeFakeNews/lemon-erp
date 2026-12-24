<template>
  <div class="line-tools">
    <span class="summary">
      <span v-if="showWeight && weight">{{ t('scm.weight.total', { weight: qty(weight, 6) }) }}</span>
      <span v-if="volume">{{ t('components.lines.volumeTotal', { n: qty(volume, 6) }) }}</span>
      <span v-if="missing">{{ t('components.lines.missing', { n: missing }) }}</span>
    </span>
    <a-space size="small" wrap>
      <DocLineExcel :items="items" :materials="materials" :append="append" :cost="columns.some(c => c.key === 'costPrice')" :pricing="pricing" :refresh="refresh" />
      <a-dropdown trigger="click">
        <a-button size="small">{{ t('components.lines.sort') }}</a-button>
        <template #overlay>
          <a-menu>
            <template v-for="key in ['material', 'qty', 'lineWeight', 'volume']" :key="key">
              <a-menu-item v-for="d in [1, -1]" :key="key + d" @click="sort(key, d)">
                {{ cols.find((c) => c.key === key)?.title }} {{ d === 1 ? '↑' : '↓' }}
              </a-menu-item>
            </template>
          </a-menu>
        </template>
      </a-dropdown>
      <TableViews :settings="settings" />
      <ColumnSettings :columns="optional" :checked="checked" :settings="settings" @update:checked="update" />
    </a-space>
  </div>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { t } from '@/locales'
import { qty } from '@/utils/number'
import { findDict } from '@/utils/dict'
import { materialsByIds } from '@/api/wms/material'
import { useDict } from '@/composables/useDict'
import { useColumns } from '@/composables/useColumns'
import ColumnSettings from './ColumnSettings.vue'
import TableViews from './TableViews.vue'
import DocLineExcel from './DocLineExcel.vue'

const props = defineProps({
  storageKey: { type: String, required: true },
  columns: { type: Array, required: true },
  items: { type: Array, required: true },
  append: Function, pricing: Boolean, refresh: Function, showWeight: Boolean
})
const dict = useDict('wms_product_type')
const materials = ref(new Map())
let seq = 0
watch(() => props.items.map((i) => i.materialId), async (ids) => {
  const current = ++seq
  const needed = [...new Set(ids.filter((id) => id && !materials.value.has(id)))]
  if (!needed.length) return
  const rows = await materialsByIds(needed)
  if (current === seq) rows.forEach((r) => materials.value.set(r.id, r))
}, { immediate: true })
const material = (r) => materials.value.get(r.materialId)
const kg = (r) => (Number(r.unitWeight ?? material(r)?.weight) || 0) * (Number(r.qty) || 0)
const cube = (r) => (Number(material(r)?.volume) || 0) * (Number(r.qty) || 0)
const weight = computed(() => props.items.reduce((sum, r) => sum + kg(r), 0))
const volume = computed(() => props.items.reduce((sum, r) => sum + cube(r), 0))
const missing = computed(() => props.items.filter((r) => r.materialId && r.qty && r.isVirtual !== 1 && material(r)?.isVirtual !== 1 && material(r)?.volume == null).length)
const cols = [
  ...props.columns.filter((c) => c.key !== 'action'),
  { title: t('wms.material.productType'), key: 'productType', width: 130,
    customRender: ({ record }) => findDict(dict.wms_product_type, material(record)?.productType)?.label || material(record)?.productType || '-' },
  { title: t('components.lines.weight'), key: 'lineWeight', width: 120, align: 'right',
    customRender: ({ record }) => kg(record) ? qty(kg(record), 6) : '-' },
  { title: t('components.lines.volume'), key: 'volume', width: 120, align: 'right',
    customRender: ({ record }) => material(record)?.volume != null ? qty(cube(record), 6) : '-' }
]
// 不隐藏必填信息和操作，避免隐藏字段后出现无法修正的表单错误。
const required = ['material', 'qty', 'price', 'slot', 'batchNo', 'serialNos', 'warehouse', 'location', 'toLocation']
const optional = cols.filter((c) => !required.includes(c.key))
const { checked, visibleColumns, settings } = useColumns(cols, props.storageKey)
function update(keys) {
  checked.value = cols.map((c) => c.key).filter((k) => required.includes(k) || keys.includes(k))
}
const shown = computed(() => [...visibleColumns.value, ...props.columns.filter((c) => c.key === 'action')])
function sort(key, d) {
  const value = { material: (r) => material(r)?.code || r.materialCode || '', qty: (r) => Number(r.qty) || 0, lineWeight: kg, volume: cube }[key]
  props.items.sort((a, b) => d * (key === 'material' ? value(a).localeCompare(value(b), undefined, { numeric: true }) : value(a) - value(b)))
}
defineExpose({ columns: shown })
</script>

<style scoped>
.line-tools, .summary { display: flex; gap: 12px; align-items: center; flex-wrap: wrap; }
.line-tools { justify-content: space-between; margin-bottom: 8px; }
.summary { font-size: 12px; color: var(--app-text-2); }
</style>
