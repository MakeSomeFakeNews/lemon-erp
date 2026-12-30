<template>
  <div class="table-page">
    <a-card :bordered="false" class="page-card table-card">
      <a-segmented v-model:value="tab" :options="tabOptions" class="tabs" />
      <template v-if="tab === 'orders'">
        <TableToolbar v-model:size="size" v-model:checked="checked" :columns="columns" :exporter="exportAll" @refresh="load">
          <a-select v-model:value="query.status" :placeholder="$t('common.field.status')" allow-clear :options="toOptions(dict.mes_op_outsource_status)" class="filter" @change="search" />
          <PartnerSelect v-model:value="query.supplierId" type="supplier" :placeholder="$t('mes.opOutsource.processor')" allow-clear class="filter-wide" @update:value="search" />
          <a-input-search v-model:value="query.keyword" :placeholder="$t('mes.opOutsource.keywordPh')" allow-clear class="filter-wide" @search="search" />
          <a-checkbox v-model:checked="query.overdue" @change="search">{{ $t('mes.opOutsource.overdueOnly') }}</a-checkbox>
          <template #extra>
            <a-button v-perm="'mes:opOutsource:add'" type="primary" @click="formRef.openCreate()">
              <template #icon><PlusOutlined /></template>{{ $t('mes.opOutsource.add') }}
            </a-button>
          </template>
        </TableToolbar>
        <a-table row-key="id" :size="size" :columns="visibleColumns" :data-source="list" :loading="loading" :pagination="pagination" :scroll="{ x: scrollX, y: '100%' }" @change="onTableChange">
          <template #bodyCell="{ column, record }">
            <template v-if="column.key === 'orderNo'"><a @click="detailRef.open(record.id)">{{ record.orderNo }}</a></template>
            <template v-else-if="column.key === 'dueDate'">
              <span :class="{ danger: record.overdue }">{{ record.dueDate || '-' }}</span>
              <a-tag v-if="record.overdue" color="red" :bordered="false" class="tag">{{ $t('mes.opOutsource.overdue') }}</a-tag>
            </template>
            <template v-else-if="['totalQty', 'atSupplierQty'].includes(column.key)">{{ formatQty(record[column.key]) }}</template>
            <template v-else-if="column.key === 'totalAmount'">{{ money(record.totalAmount) }}</template>
            <template v-else-if="column.key === 'status'"><DictTag type="mes_op_outsource_status" :value="record.status" /></template>
            <template v-else-if="column.key === 'action'"><TableActions :actions="rowActions(record)" /></template>
          </template>
        </a-table>
      </template>
      <AtSupplierTable v-else @open="(id) => detailRef.open(id)" />
    </a-card>

    <OpOutsourceForm ref="formRef" @success="onChanged" />
    <OpOutsourceDetail ref="detailRef" @edit="(d) => formRef.openEdit(d)" @changed="load" />
  </div>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { PlusOutlined } from '@ant-design/icons-vue'
import { useI18n } from 'vue-i18n'
import DictTag from '@/components/DictTag.vue'
import TableToolbar from '@/components/TableToolbar.vue'
import TableActions from '@/components/common/TableActions.vue'
import { actionColumn } from '@/components/common/tableActions'
import PartnerSelect from '@/components/scm/PartnerSelect.vue'
import { formatQty } from '@/components/wms/wms'
import { deleteOpOutsource, pageOpOutsource } from '@/api/mes/opOutsource'
import { useAction } from '@/composables/useAction'
import { useColumns } from '@/composables/useColumns'
import { useDict } from '@/composables/useDict'
import { useRouteOpen } from '@/composables/useRouteOpen'
import { useTable } from '@/composables/useTable'
import { OpOutsourceStatus } from '@/constants/enums'
import { toOptions } from '@/utils/dict'
import { money } from '@/utils/number'
import AtSupplierTable from './AtSupplierTable.vue'
import OpOutsourceDetail from './OpOutsourceDetail.vue'
import OpOutsourceForm from './OpOutsourceForm.vue'

/** 工序委外：把工单某道工序的在制品发给加工商加工（电镀、热处理等），收回后继续下道工序 */
const dict = useDict('mes_op_outsource_status')
const { t } = useI18n()
const tab = ref('orders')
const tabOptions = [
  { value: 'orders', label: t('mes.opOutsource.orders') },
  { value: 'atSupplier', label: t('mes.opOutsource.atSupplier') }
]
const formRef = ref()
const detailRef = ref()

const columns = [
  { title: t('mes.opOutsource.no'), key: 'orderNo', dataIndex: 'orderNo', width: 160 },
  { title: t('mes.opOutsource.processor'), dataIndex: 'supplierName', width: 180, ellipsis: true },
  { title: t('mes.opOutsource.orderDate'), dataIndex: 'orderDate', width: 110 },
  { title: t('mes.opOutsource.dueDate'), key: 'dueDate', width: 160 },
  { title: t('mes.opOutsource.qty'), key: 'totalQty', width: 100, align: 'right' },
  { title: t('mes.opOutsource.atSupplierQty'), key: 'atSupplierQty', width: 110, align: 'right' },
  { title: t('mes.opOutsource.amount'), key: 'totalAmount', width: 120, align: 'right' },
  { title: t('common.field.status'), key: 'status', width: 90, dict: 'mes_op_outsource_status' },
  { title: t('mes.wo.preparedByCol'), dataIndex: 'createByName', width: 100 },
  { title: t('common.field.remark'), dataIndex: 'remark', width: 160, ellipsis: true },
  actionColumn(3, [t('common.action.view')])
]
const { checked, visibleColumns, scrollX } = useColumns(columns, 'mes-op-outsource')
const query = reactive({ status: undefined, supplierId: undefined, keyword: undefined, overdue: false })
const { list, loading, size, pagination, load, search, onTableChange, exportAll } = useTable(pageOpOutsource, query, {
  params: (q) => ({ ...q, overdue: q.overdue || undefined })
})
onMounted(load)
useRouteOpen({ keyword: (kw) => (query.keyword = kw), reload: () => search() })

const rowActions = (record) => [
  { type: 'view', onClick: () => detailRef.value.open(record.id) },
  { type: 'edit', show: record.status === OpOutsourceStatus.DRAFT, perm: 'mes:opOutsource:add', onClick: () => formRef.value.openEdit(record) },
  { type: 'delete', show: record.status === OpOutsourceStatus.DRAFT, perm: 'mes:opOutsource:add', confirm: t('mes.opOutsource.deleteConfirm'), onClick: () => remove(record.id) }
]
const remove = useAction(deleteOpOutsource, { successKey: 'common.msg.deleteSuccess', reload: () => load() })

function onChanged() {
  load()
  detailRef.value.reload()
}
</script>

<style scoped>
.tabs {
  flex: none;
  align-self: flex-start;
  margin-bottom: 12px;
}
.filter {
  width: 130px;
}
.filter-wide {
  width: 200px;
}
.danger {
  color: var(--status-critical);
}
.tag {
  margin-left: 6px;
}
</style>
