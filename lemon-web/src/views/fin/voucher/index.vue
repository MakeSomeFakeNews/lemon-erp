<template>
  <div class="table-page">
    <a-card v-show="showSearch" :bordered="false" class="page-card">
      <SearchForm :model="query" @search="search" @reset="resetQuery">
        <a-form-item :label="$t('fin.voucher.period')" name="period">
          <PeriodPicker v-model:value="query.period" style="width: 100%" />
        </a-form-item>
        <a-form-item :label="$t('common.field.status')" name="status">
          <a-select v-model:value="query.status" :placeholder="$t('common.placeholder.all')" allow-clear :options="toOptions(dict.fin_voucher_status)" />
        </a-form-item>
        <a-form-item :label="$t('fin.voucher.source')" name="sourceType">
          <a-select v-model:value="query.sourceType" :placeholder="$t('common.placeholder.all')" allow-clear :options="toOptions(dict.fin_voucher_source)" />
        </a-form-item>
        <a-form-item :label="$t('common.field.keyword')" name="keyword">
          <a-input v-model:value="query.keyword" :placeholder="$t('fin.voucher.keywordPh')" allow-clear />
        </a-form-item>
        <a-form-item :label="$t('fin.voucher.account')" name="accountId">
          <AccountSelect v-model:value="query.accountId" all allow-clear :placeholder="$t('fin.voucher.accountPh')" />
        </a-form-item>
      </SearchForm>
    </a-card>

    <a-card :bordered="false" class="page-card table-card">
      <TableToolbar
        :exporter="exportAll"
        v-model:size="size"
        v-model:checked="checked"
        v-model:show-search="showSearch"
        :columns="columns"
        @refresh="load"
      >
        <a-button v-perm="'fin:voucher:add'" type="primary" @click="form.openCreate()">
          <template #icon><PlusOutlined /></template>{{ $t('fin.voucher.add') }}
        </a-button>
        <a-button v-perm="'fin:voucher:audit'" :disabled="!byStatus('DRAFT').length" @click="batch('audit', $t('common.action.audit'), byStatus('DRAFT'))">
          {{ $t('fin.voucher.withCount', { action: $t('common.action.audit'), n: byStatus('DRAFT').length }) }}
        </a-button>
        <a-button v-perm="'fin:voucher:post'" :disabled="!byStatus('AUDITED').length" @click="batch('post', $t('fin.voucher.post'), byStatus('AUDITED'))">
          {{ $t('fin.voucher.withCount', { action: $t('fin.voucher.post'), n: byStatus('AUDITED').length }) }}
        </a-button>
        <a-dropdown>
          <a-button>{{ $t('common.action.more') }} <DownOutlined /></a-button>
          <template #overlay>
            <a-menu>
              <a-menu-item v-if="userStore.hasPerm('fin:voucher:audit')" :disabled="!byStatus('AUDITED').length" @click="batch('unaudit', $t('common.action.unaudit'), byStatus('AUDITED'))">
                {{ $t('fin.voucher.withCount', { action: $t('common.action.unaudit'), n: byStatus('AUDITED').length }) }}
              </a-menu-item>
              <a-menu-item v-if="userStore.hasPerm('fin:voucher:post')" :disabled="!byStatus('POSTED').length" @click="batch('unpost', $t('fin.voucher.unpost'), byStatus('POSTED'))">
                {{ $t('fin.voucher.withCount', { action: $t('fin.voucher.unpost'), n: byStatus('POSTED').length }) }}
              </a-menu-item>
              <a-menu-item v-if="userStore.hasPerm('fin:voucher:remove')" danger :disabled="!deletable.length" @click="removeSelected">
                {{ $t('fin.voucher.withCount', { action: $t('common.action.delete'), n: deletable.length }) }}
              </a-menu-item>
            </a-menu>
          </template>
        </a-dropdown>
      </TableToolbar>

      <a-table
        row-key="id"
        :size="size"
        :columns="visibleColumns"
        :data-source="list"
        :loading="loading"
        :pagination="pagination"
        :row-selection="rowSelection"
        :scroll="{ x: scrollX + 32, y: '100%' }"
        @change="onTableChange"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'voucherNo'">
            <a @click="openDetail(record)">{{ record.voucherNo }}</a>
            <div class="sub-text">{{ periodText(record.period) }}</div>
          </template>
          <template v-else-if="column.key === 'amount'">
            <span :class="{ neg: Number(record.totalDebit) < 0 }">{{ baseMoney.symbol }}{{ formatMoney(record.totalDebit) }}</span>
          </template>
          <template v-else-if="column.key === 'status'">
            <DictTag type="fin_voucher_status" :value="record.status" />
            <a-tag v-if="record.reversalOf" color="red" :bordered="false">{{ $t('fin.voucher.red') }}</a-tag>
            <a-tag v-if="record.reversed === 1" color="orange" :bordered="false">{{ $t('fin.voucher.reversed') }}</a-tag>
          </template>
          <template v-else-if="column.key === 'source'">
            <DictTag type="fin_voucher_source" :value="record.sourceType" />
            <div v-if="record.sourceNo" class="sub-text">{{ record.sourceNo }}</div>
          </template>
          <template v-else-if="column.key === 'people'">
            <div>{{ record.createByName || '-' }}</div>
            <div class="sub-text">{{ record.postByName ? $t('fin.voucher.postedBy', { name: record.postByName }) : record.auditByName ? $t('fin.voucher.auditedBy', { name: record.auditByName }) : $t('fin.voucher.unaudited') }}</div>
          </template>
          <template v-else-if="column.key === 'action'">
            <TableActions :actions="rowActions(record)" />
          </template>
        </template>
      </a-table>
    </a-card>

    <VoucherForm ref="form" @success="onSaved" />
    <VoucherDetail ref="detailRef" v-model:open="detailOpen" :voucher-id="detailId" @edit="onEdit" @changed="load" @reversed="(id) => openDetail({ id })" />
    <ReverseModal v-model:open="reverseOpen" :voucher="reverseTarget" @success="onReversed" />
  </div>
</template>

<script setup>
import { baseMoney } from '@/utils/baseCurrency'
import { useQuickCreate } from '@/composables/useQuickCreate'
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { DownOutlined, PlusOutlined } from '@ant-design/icons-vue'
import DictTag from '@/components/DictTag.vue'
import SearchForm from '@/components/SearchForm.vue'
import TableToolbar from '@/components/TableToolbar.vue'
import TableActions from '@/components/common/TableActions.vue'
import { actionColumn } from '@/components/common/tableActions'
import AccountSelect from '@/components/fin/AccountSelect.vue'
import PeriodPicker from '@/components/fin/PeriodPicker.vue'
import VoucherDetail from '@/components/fin/VoucherDetail.vue'
import VoucherForm from '@/components/fin/VoucherForm.vue'
import ReverseModal from '@/components/fin/ReverseModal.vue'
import { deleteVoucher, pageVoucher, voucherAction } from '@/api/fin'
import { useColumns } from '@/composables/useColumns'
import { useDict } from '@/composables/useDict'
import { useTable } from '@/composables/useTable'
import { useAction } from '@/composables/useAction'
import { useUserStore } from '@/store/user'
import { toOptions } from '@/utils/dict'
import { canDeleteVoucher, canReverse, currentPeriod, formatMoney, periodText } from '@/components/fin/fin'

import { VoucherSource, VoucherStatus } from '@/constants/enums'
const { t } = useI18n()
const userStore = useUserStore()
const dict = useDict('fin_voucher_status', 'fin_voucher_source')

const columns = [
  { title: t('fin.voucher.voucherNo'), key: 'voucherNo', width: 140, sortable: true },
  { title: t('common.field.date'), dataIndex: 'voucherDate', width: 110, sortable: true },
  { title: t('fin.voucher.summary'), dataIndex: 'summary', width: 260, sortable: true, ellipsis: true },
  { title: t('common.field.amount'), key: 'amount', width: 140, sortable: true, align: 'right' },
  { title: t('common.field.status'), key: 'status', width: 150, sortable: true, dict: 'fin_voucher_status' },
  { title: t('fin.voucher.source'), key: 'source', width: 160, sortable: true, dict: 'fin_voucher_source' },
  { title: t('fin.voucher.people'), key: 'people', width: 170 },
  actionColumn(3, [t('common.action.view')])
]
// 行操作：查看；手工录入的草稿可编辑；可冲销的凭证冲销
const rowActions = (record) => [
  { type: 'view', onClick: () => openDetail(record) },
  {
    type: 'edit',
    show: record.status === VoucherStatus.DRAFT && record.sourceType === VoucherSource.MANUAL,
    perm: 'fin:voucher:edit',
    onClick: () => form.value.openEdit(record)
  },
  { type: 'reverse', label: t('fin.voucher.reverse'), show: canReverse(record), perm: 'fin:voucher:reverse', onClick: () => openReverse(record) }
]
const showSearch = ref(true)

const emptyQuery = () => ({ period: currentPeriod(), status: undefined, sourceType: undefined, keyword: undefined, accountId: undefined })
const query = reactive(emptyQuery())
const { list, loading, size, pagination, selectedKeys, rowSelection, load, search, onTableChange, exportAll, sorter } = useTable(pageVoucher, query)
const { checked, visibleColumns, scrollX } = useColumns(columns, 'fin-voucher', { sorter })

function resetQuery() {
  Object.assign(query, emptyQuery())
  search()
}

onMounted(load)

const byStatus = (status) => list.value.filter((r) => selectedKeys.value.includes(r.id) && r.status === status).map((r) => r.id)

const clearAndLoad = () => {
  selectedKeys.value = []
  load()
}

const batch = useAction((action, label, ids) => voucherAction(action, ids), {
  confirm: (action, label, ids) => t('fin.voucher.batchConfirm', { action: label, n: ids.length }),
  successKey: (res, action, label) => t('fin.voucher.actionSuccess', { action: label }),
  reload: clearAndLoad
})

const deletable = computed(() => list.value.filter((r) => selectedKeys.value.includes(r.id) && canDeleteVoucher(r)).map((r) => r.id))

const removeSelected = useAction(() => deleteVoucher(deletable.value), {
  confirm: () => ({ title: t('fin.voucher.deleteConfirm', { n: deletable.value.length }), okType: 'danger' }),
  successKey: 'common.msg.deleteSuccess',
  reload: clearAndLoad
})

const form = ref()
const detailRef = ref()
const detailOpen = ref(false)
const detailId = ref()
function openDetail(record) {
  detailId.value = record.id
  detailOpen.value = true
}
function onEdit(record) {
  form.value.openEdit(record)
}
const reverseOpen = ref(false)
const reverseTarget = ref()
function openReverse(record) {
  reverseTarget.value = record
  reverseOpen.value = true
}
function onReversed(id) {
  load()
  if (id) openDetail({ id })
}
function onSaved(id) {
  load()
  // 从详情进入的编辑：返回详情并刷新
  if (detailOpen.value && (!id || id === detailId.value)) detailRef.value?.reload()
  else if (id) openDetail({ id })
}

useQuickCreate(`fin:voucher:add`, () => form.value.openCreate())
</script>

<style scoped>
.neg {
  color: #cf1322;
}
.sub-text {
  color: var(--app-text-3);
  font-size: 12px;
}
</style>
