<template>
  <div class="table-page">
    <a-card :bordered="false" class="page-card table-card">
      <div class="toolbar">
        <a-segmented v-model:value="tab" :options="tabs" @change="search" />
        <a-input-search v-model:value="query.keyword" :placeholder="$t('mes.dispatch.keywordPh')" allow-clear class="filter" @search="search" />
      </div>
      <a-table row-key="id" size="middle" :columns="columns" :data-source="list" :loading="loading" :pagination="pagination" :scroll="{ x: 1130, y: '100%' }" @change="onTableChange">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'op'">
            <div><b>{{ record.opSeq }} {{ record.opName }}</b></div>
            <div class="sub-text">{{ record.workCenterName }}<template v-if="record.equipmentName"> · {{ record.equipmentName }}</template></div>
          </template>
          <template v-else-if="column.key === 'wo'">
            <div>{{ record.woNo }}</div>
            <div class="sub-text">{{ record.materialCode }} {{ record.materialName }} {{ record.spec }}</div>
          </template>
          <template v-else-if="column.key === 'remaining'"><b>{{ formatQty(record.remainingQty) }}</b> {{ record.unit }}</template>
          <template v-else-if="column.key === 'done'">{{ $t('mes.dispatch.progressText', { good: formatQty(record.goodQty), scrap: formatQty(record.scrapQty), qty: formatQty(record.qty) }) }}</template>
          <template v-else-if="column.key === 'planDate'"><span :class="{ danger: record.overdue }">{{ record.planDate || '-' }}</span><div v-if="record.shiftName" class="sub-text">{{ record.shiftName }}</div></template>
          <template v-else-if="column.key === 'team'">
            <a-tag v-if="!record.userId" color="blue" :bordered="false">{{ record.deptName }}</a-tag>
            <span v-else>{{ $t('mes.dispatch.self') }}</span>
          </template>
          <template v-else-if="column.key === 'action'">
            <a-button v-if="record.status === DispatchStatus.PENDING" type="primary" size="small" @click="reportRef.open(record.id)">{{ $t('mes.wo.report') }}</a-button>
          </template>
        </template>
      </a-table>
    </a-card>
    <TaskReportModal ref="reportRef" @success="load" />
  </div>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { formatQty } from '@/components/wms/wms'
import { pageMyTask } from '@/api/mes/dispatch'
import { useTable } from '@/composables/useTable'
import { DispatchStatus } from '@/constants/enums'
import TaskReportModal from './TaskReportModal.vue'

/** 我的任务：派给本人或本人班组的工序任务，直接报工 */
const { t } = useI18n()
const reportRef = ref()
const tabs = [
  { value: 'pending', label: t('mes.dispatch.pending') },
  { value: 'done', label: t('mes.dispatch.finished') }
]
const columns = [
  { title: t('mes.wo.op'), key: 'op', width: 170 },
  { title: t('mes.dispatch.woNo'), key: 'wo', width: 280 },
  { title: t('mes.dispatch.remaining'), key: 'remaining', width: 120, align: 'right' },
  { title: t('mes.dispatch.progress'), key: 'done', width: 220 },
  { title: t('mes.dispatch.planDate'), key: 'planDate', width: 110 },
  { title: t('mes.dispatch.assignee'), key: 'team', width: 110 },
  { title: t('common.field.remark'), dataIndex: 'remark', width: 160, ellipsis: true },
  { title: '', key: 'action', width: 80, fixed: 'right' }
]
const tab = ref('pending')
const query = reactive({ keyword: undefined })
const { list, loading, pagination, load, search, onTableChange } = useTable(pageMyTask, query, { params: (q) => ({ ...q, done: tab.value === 'done' }) })
onMounted(load)
</script>

<style scoped>
.toolbar {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  margin-bottom: 12px;
}
.filter {
  width: 220px;
}
.sub-text {
  color: var(--app-text-3);
  font-size: 12px;
}
.danger {
  color: var(--status-critical);
}
</style>
