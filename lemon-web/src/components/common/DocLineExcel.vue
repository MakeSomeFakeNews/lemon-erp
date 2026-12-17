<template>
  <a-button size="small" @click="visible = true">{{ t('components.lines.import') }}</a-button>
  <a-button size="small" :disabled="!items.length" @click="download">{{ t('components.lines.export') }}</a-button>
  <ImportModal v-model:open="visible" :title="t('components.lines.sheet')" :columns="columns" :importer="upload" @success="visible = false">
    <template #extra>
      <a-alert type="warning" show-icon :message="t(append ? 'components.lines.appendHint' : 'components.lines.updateHint')" />
    </template>
  </ImportModal>
</template>

<script setup>
import { computed, ref } from 'vue'
import { t } from '@/locales'
import { unitCosts } from '@/api/wms/stock'
import { useUserStore } from '@/store/user'
import { writeExcel } from '@/utils/excel'
import { materialsByCodes } from '@/api/wms/material'
import ImportModal from '@/components/ImportModal.vue'

const props = defineProps({ items: Array, materials: Map, append: Function, pricing: Boolean, cost: Boolean, refresh: Function })
const user = useUserStore()
const visible = ref(false)
const columns = computed(() => [
  { key: 'line', title: t('components.lines.line'), type: 'int' },
  { key: 'code', title: t('components.lines.code'), required: true, width: 22 },
  { key: 'name', title: t('wms.common.material'), width: 28 },
  { key: 'qty', title: t('common.field.quantity'), type: 'number', required: true },
  ...(props.pricing ? [{ key: 'price', title: t('scm.trade.taxPrice'), type: 'number' }] : []),
  { key: 'weight', title: t('components.lines.weight'), width: 18 },
  { key: 'volume', title: t('components.lines.volume'), width: 18 }
])
function download() {
  const data = []
  props.items.forEach((r, index) => {
    if (!r.materialId || r.gift) return
    const m = props.materials.get(r.materialId)
    const code = m?.code || r.materialCode
    const weight = r.unitWeight ?? m?.weight
    data.push([index + 1, code, m?.name || r.materialName, r.qty, ...(props.pricing ? [r.price] : []),
      weight != null ? Number((weight * r.qty).toFixed(6)) : null, m?.volume != null ? Number((m.volume * r.qty).toFixed(6)) : null])
  })
  return writeExcel(t('components.lines.sheet'), columns.value, data)
}

async function upload({ rows }) {
  const invalid = (rowNum, key) => ({ total: rows.length, imported: 0, errors: [{ rowNum, message: t('components.lines.' + key) }] })
  const target = props.items
  const newRows = rows.filter(({ data }) => data.line == null)
  if (rows.length > 500 || target.filter((i) => i.materialId).length + newRows.length > 500) return invalid(1, 'limit')
  if (newRows.length && !props.append) return invalid(newRows[0].rowNum, 'lineRequired')
  const codes = [...new Set(newRows.map(({ data }) => data.code))]
  const found = codes.length ? await materialsByCodes(codes) : []
  const byCode = new Map(found.map((m) => [m.code, m]))
  const costs = props.cost && found.length && user.hasPerm('wms:stock:cost') ? await unitCosts(found.map((m) => m.id)) : {}
  const changed = new Set()
  if (target !== props.items) return invalid(1, 'mismatch')
  for (const { rowNum, data: d } of rows) {
    const row = target[d.line - 1]
    const m = d.line == null ? byCode.get(d.code) : props.materials.get(row?.materialId)
    if (!m || m.code !== d.code || (d.line != null && (row.gift || changed.has(row)))) return invalid(rowNum, 'mismatch')
    if (d.line != null) changed.add(row)
    if (!(d.qty > 0 && d.qty < 1e12) || Number(d.qty.toFixed(m.serialEnabled === 1 ? 0 : 4)) !== d.qty) return invalid(rowNum, 'badQty')
    if (d.price != null && (!(d.price >= 0 && d.price < 1e12) || Number(d.price.toFixed(4)) !== d.price)) return invalid(rowNum, 'badPrice')
  }
  const updates = rows.map(({ data: d }) => ({ d, row: target[d.line - 1] }))
  const added = []
  for (const { d, row } of updates) {
    const item = row || props.append(byCode.get(d.code))
    item.qty = d.qty
    if (!row && costs[item.materialId] != null) item.costPrice = Number(costs[item.materialId])
    if (props.pricing && d.price != null) Object.assign(item, { price: d.price, priceAuto: false })
    added.push(item)
  }
  if (newRows.length) {
    for (let i = target.length - 1; i >= 0; i--) {
      if (!target[i].materialId && target[i].qty == null && !target[i].remark) target.splice(i, 1)
    }
  }
  props.refresh?.(added)
  return { total: rows.length, imported: rows.length, errors: [] }
}
</script>
