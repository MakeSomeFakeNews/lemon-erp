<template>
  <TableToolbar v-model:size="size" v-model:checked="checked" :columns="columns" :exporter="exportAll" @refresh="load">
    <a-select v-model:value="query.result" :placeholder="$t('mes.eqCheck.result')" allow-clear :options="toOptions(dict.mes_check_result)" class="filter" @change="search" />
    <a-range-picker v-model:value="range" value-format="YYYY-MM-DD" @change="search" />
    <a-input-search v-model:value="query.keyword" :placeholder="$t('mes.eqCheck.keywordPh')" allow-clear class="filter-wide" @search="search" />
  </TableToolbar>
  <a-table row-key="id" :size="size" :columns="visibleColumns" :data-source="list" :loading="loading" :pagination="pagination" :scroll="{ x: scrollX, y: '100%' }" @change="onTableChange">
    <template #bodyCell="{ column, record }">
      <template v-if="column.key === 'equipment'">{{ record.equipmentCode }} {{ record.equipmentName }}</template>
      <template v-else-if="column.key === 'result'"><DictTag type="mes_check_result" :value="record.result" /></template>
      <template v-else-if="column.key === 'action'"><TableActions :actions="[{ type: 'view', onClick: () => emit('open', record.id) }]" /></template>
    </template>
  </a-table>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import DictTag from '@/components/DictTag.vue'
import TableToolbar from '@/components/TableToolbar.vue'
import TableActions from '@/components/common/TableActions.vue'
import { actionColumn } from '@/components/common/tableActions'
import { pageEquipmentCheck } from '@/api/mes/equipmentCheck'
import { useColumns } from '@/composables/useColumns'
import { useDict } from '@/composables/useDict'
import { useTable } from '@/composables/useTable'
import { toOptions } from '@/utils/dict'

/** 点检记录。触发 open(记录 ID) */
const emit = defineEmits(['open'])
const { t } = useI18n()
const dict = useDict('mes_check_result')
const range = ref()
const columns = [
  { title: t('mes.eqCheck.checkTime'), dataIndex: 'createTime', width: 170 },
  { title: t('mes.eqCheck.equipment'), key: 'equipment', width: 220, ellipsis: true },
  { title: t('mes.wo.workCenter'), dataIndex: 'workCenterName', width: 130 },
  { title: t('mes.eqCheck.result'), key: 'result', width: 90, dict: 'mes_check_result' },
  { title: t('mes.eqCheck.checker'), dataIndex: 'createByName', width: 110 },
  { title: t('mes.eqCheck.maintenanceNo'), dataIndex: 'maintenanceNo', width: 150 },
  { title: t('common.field.remark'), dataIndex: 'remark', width: 180, ellipsis: true },
  actionColumn(1, [t('common.action.view')])
]
const { checked, visibleColumns, scrollX } = useColumns(columns, 'mes-equipment-check')
const query = reactive({ result: undefined, keyword: undefined })
const { list, loading, size, pagination, load, search, onTableChange, exportAll } = useTable(pageEquipmentCheck, query, {
  params: (q) => ({ ...q, begin: range.value?.[0], end: range.value?.[1] })
})
onMounted(load)
</script>

<style scoped>
.filter {
  width: 120px;
}
.filter-wide {
  width: 200px;
}
</style>
