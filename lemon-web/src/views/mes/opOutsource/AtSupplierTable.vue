<template>
  <TableToolbar v-model:size="size" v-model:checked="checked" :columns="columns" :exporter="exportAll" @refresh="load">
    <PartnerSelect v-model:value="query.supplierId" type="supplier" :placeholder="$t('mes.opOutsource.processor')" allow-clear class="filter" @update:value="search" />
    <a-input-search v-model:value="query.keyword" :placeholder="$t('mes.opOutsource.keywordPh')" allow-clear class="filter" @search="search" />
    <a-checkbox v-model:checked="query.overdue" @change="search">{{ $t('mes.opOutsource.overdueOnly') }}</a-checkbox>
  </TableToolbar>
  <a-table row-key="itemId" :size="size" :columns="visibleColumns" :data-source="list" :loading="loading" :pagination="pagination" :scroll="{ x: scrollX, y: '100%' }" @change="onTableChange">
    <template #bodyCell="{ column, record }">
      <template v-if="column.key === 'orderNo'"><a @click="emit('open', record.orderId)">{{ record.orderNo }}</a></template>
      <template v-else-if="column.key === 'op'">{{ record.opSeq }} {{ record.opName }}</template>
      <template v-else-if="column.key === 'material'">{{ record.materialCode }} {{ record.materialName }}</template>
      <template v-else-if="['atSupplierQty', 'checkingQty'].includes(column.key)">{{ formatQty(record[column.key]) }} {{ record.unit }}</template>
      <template v-else-if="column.key === 'dueDate'"><span :class="{ danger: record.overdue }">{{ record.dueDate || '-' }}</span></template>
    </template>
  </a-table>
</template>

<script setup>
import { onMounted, reactive } from 'vue'
import { useI18n } from 'vue-i18n'
import TableToolbar from '@/components/TableToolbar.vue'
import PartnerSelect from '@/components/scm/PartnerSelect.vue'
import { formatQty } from '@/components/wms/wms'
import { pageAtSupplier } from '@/api/mes/opOutsource'
import { useColumns } from '@/composables/useColumns'
import { useTable } from '@/composables/useTable'

/** 加工商在制：已发出还没有收回、收回待检的工序，按要求收回日期排列；点击单号触发 open(委外单 ID) */
const emit = defineEmits(['open'])
const { t } = useI18n()
const columns = [
  { title: t('mes.opOutsource.processor'), dataIndex: 'supplierName', width: 180, ellipsis: true },
  { title: t('mes.opOutsource.no'), key: 'orderNo', dataIndex: 'orderNo', width: 160 },
  { title: t('mes.inspection.wo'), dataIndex: 'woNo', width: 150 },
  { title: t('mes.wo.op'), key: 'op', width: 130, exportValue: (r) => `${r.opSeq} ${r.opName}` },
  { title: t('mes.wo.product'), key: 'material', width: 220, exportValue: (r) => `${r.materialCode} ${r.materialName}` },
  { title: t('mes.opOutsource.atSupplierQty'), key: 'atSupplierQty', width: 120, align: 'right' },
  { title: t('mes.opOutsource.checkingQty'), key: 'checkingQty', width: 100, align: 'right' },
  { title: t('mes.opOutsource.lastSend'), dataIndex: 'lastSendDate', width: 110 },
  { title: t('mes.opOutsource.dueDate'), key: 'dueDate', dataIndex: 'dueDate', width: 110 }
]
const { checked, visibleColumns, scrollX } = useColumns(columns, 'mes-op-outsource-at')
const query = reactive({ supplierId: undefined, keyword: undefined, overdue: false })
const { list, loading, size, pagination, load, search, onTableChange, exportAll } = useTable(pageAtSupplier, query, {
  params: (q) => ({ ...q, overdue: q.overdue || undefined })
})
onMounted(load)
</script>

<style scoped>
.filter {
  width: 200px;
}
.danger {
  color: var(--status-critical);
}
</style>
