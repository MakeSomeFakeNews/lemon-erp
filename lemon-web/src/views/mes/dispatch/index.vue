<template>
  <div class="table-page">
    <a-card :bordered="false" class="page-card table-card">
      <a-segmented v-model:value="tab" :options="tabOptions" class="tabs" />
      <CandidateTable v-if="tab === 'candidates'" ref="candidateRef" v-model:keyword="query.keyword" @dispatch="(rows) => formRef.openCreate(rows)" />
      <template v-else>
        <TableToolbar v-model:size="size" v-model:checked="checked" :columns="columns" :exporter="exportAll" @refresh="load">
          <a-select v-model:value="query.status" :placeholder="$t('common.field.status')" allow-clear :options="toOptions(dict.mes_dispatch_status)" class="filter" @change="search" />
          <IdentityUserSelect v-model:value="query.userId" :placeholder="$t('mes.dispatch.user')" allow-clear class="filter-wide" @update:value="search" />
          <WorkCenterSelect v-model:value="query.workCenterId" :placeholder="$t('mes.wo.workCenter')" allow-clear class="filter-wide" @update:value="search" />
          <a-input-search v-model:value="query.keyword" :placeholder="$t('mes.dispatch.keywordPh')" allow-clear class="filter-wide" @search="search" />
        </TableToolbar>
        <a-table row-key="id" :size="size" :columns="visibleColumns" :data-source="list" :loading="loading" :pagination="pagination" :scroll="{ x: scrollX, y: '100%' }" @change="onTableChange">
          <template #bodyCell="{ column, record }">
            <template v-if="column.key === 'material'">{{ record.materialCode }} {{ record.materialName }}</template>
            <template v-else-if="column.key === 'op'">{{ record.opSeq }} {{ record.opName }}</template>
            <template v-else-if="column.key === 'assignee'">
              <div>{{ record.userName || record.deptName || '-' }}</div>
              <div v-if="record.equipmentName" class="sub-text">{{ record.equipmentName }}</div>
            </template>
            <template v-else-if="column.key === 'progress'">
              <a-progress :percent="pct(Number(record.goodQty) + Number(record.scrapQty), record.qty)" size="small" />
              <div class="sub-text">{{ $t('mes.dispatch.progressText', { good: formatQty(record.goodQty), scrap: formatQty(record.scrapQty), qty: formatQty(record.qty) }) }}</div>
            </template>
            <template v-else-if="column.key === 'planDate'"><span :class="{ danger: record.overdue }">{{ record.planDate || '-' }}</span><div v-if="record.shiftName" class="sub-text">{{ record.shiftName }}</div></template>
            <template v-else-if="column.key === 'status'"><DictTag type="mes_dispatch_status" :value="record.status" /></template>
            <template v-else-if="column.key === 'action'"><TableActions :actions="rowActions(record)" /></template>
          </template>
        </a-table>
      </template>
    </a-card>
    <DispatchForm ref="formRef" @success="onChanged" />
  </div>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import DictTag from '@/components/DictTag.vue'
import TableToolbar from '@/components/TableToolbar.vue'
import IdentityUserSelect from '@/components/common/IdentityUserSelect.vue'
import TableActions from '@/components/common/TableActions.vue'
import { actionColumn } from '@/components/common/tableActions'
import WorkCenterSelect from '@/components/mes/WorkCenterSelect.vue'
import { formatQty } from '@/components/wms/wms'
import { cancelDispatch, pageDispatch } from '@/api/mes/dispatch'
import { useAction } from '@/composables/useAction'
import { useColumns } from '@/composables/useColumns'
import { useDict } from '@/composables/useDict'
import { useRouteOpen } from '@/composables/useRouteOpen'
import { useTable } from '@/composables/useTable'
import { DispatchStatus } from '@/constants/enums'
import { toOptions } from '@/utils/dict'
import { pct } from '../wo/wo'
import CandidateTable from './CandidateTable.vue'
import DispatchForm from './DispatchForm.vue'

/** 派工：待派工的工序 → 派给人员 / 班组 / 设备；派工单的进度、改派、取消。不派工的工序照常报工 */
const dict = useDict('mes_dispatch_status')
const { t } = useI18n()
const tab = ref('candidates')
const tabOptions = [
  { value: 'candidates', label: t('mes.dispatch.candidates') },
  { value: 'list', label: t('mes.dispatch.list') }
]
const formRef = ref()
const candidateRef = ref()

const columns = [
  { title: t('mes.dispatch.woNo'), dataIndex: 'woNo', width: 150 },
  { title: t('mes.wo.product'), key: 'material', width: 220, ellipsis: true },
  { title: t('mes.wo.op'), key: 'op', width: 130 },
  { title: t('mes.wo.workCenter'), dataIndex: 'workCenterName', width: 120 },
  { title: t('mes.dispatch.assignee'), key: 'assignee', width: 140 },
  { title: t('mes.dispatch.progress'), key: 'progress', width: 210 },
  { title: t('mes.dispatch.planDate'), key: 'planDate', width: 110 },
  { title: t('common.field.status'), key: 'status', width: 90, dict: 'mes_dispatch_status' },
  { title: t('mes.dispatch.dispatcher'), dataIndex: 'createByName', width: 100 },
  { title: t('common.field.remark'), dataIndex: 'remark', width: 150, ellipsis: true },
  actionColumn(2, [t('mes.dispatch.reassign'), t('mes.dispatch.cancel')])
]
const { checked, visibleColumns, scrollX } = useColumns(columns, 'mes-dispatch')
const query = reactive({ status: DispatchStatus.PENDING, userId: undefined, workCenterId: undefined, keyword: undefined })
const { list, loading, size, pagination, load, search, onTableChange, exportAll } = useTable(pageDispatch, query)
onMounted(load)
useRouteOpen({ keyword: (kw) => (query.keyword = kw), reload: () => onChanged() })

const rowActions = (record) => [
  { type: 'edit', label: t('mes.dispatch.reassign'), show: record.status === DispatchStatus.PENDING, perm: 'mes:dispatch:edit', onClick: () => formRef.value.openEdit(record) },
  { type: 'delete', label: t('mes.dispatch.cancel'), show: record.status === DispatchStatus.PENDING, perm: 'mes:dispatch:edit', confirm: t('mes.dispatch.cancelConfirm'), onClick: () => cancel(record.id) }
]
const cancel = useAction(cancelDispatch, { successKey: 'mes.dispatch.cancelled', reload: () => onChanged() })

function onChanged() {
  search()
  candidateRef.value?.reload()
}
</script>

<style scoped>
.tabs {
  flex: none;
  align-self: flex-start;
  margin-bottom: 12px;
}
.filter {
  width: 120px;
}
.filter-wide {
  width: 180px;
}
.danger {
  color: var(--status-critical);
}
.sub-text {
  color: var(--app-text-3);
  font-size: 12px;
}
</style>
