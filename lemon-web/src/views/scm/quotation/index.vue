<template>
  <div class="table-page">
    <a-card v-show="showSearch" :bordered="false" class="page-card">
      <SearchForm :model="query" @search="search" @reset="resetQuery">
        <a-form-item :label="$t('common.field.keyword')" name="keyword">
          <a-input v-model:value="query.keyword" :placeholder="$t('scm.quotation.keywordPh')" allow-clear />
        </a-form-item>
        <a-form-item :label="$t('scm.quotation.customer')" name="customerId">
          <PartnerSelect v-model:value="query.customerId" type="customer" :placeholder="$t('common.placeholder.all')" allow-clear />
        </a-form-item>
        <a-form-item :label="$t('common.field.status')" name="status">
          <a-select v-model:value="query.status" :placeholder="$t('common.placeholder.all')" allow-clear :options="toOptions(dict.scm_quotation_status)" />
        </a-form-item>
      </SearchForm>
    </a-card>

    <a-card :bordered="false" class="page-card table-card">
      <TableToolbar
        v-model:size="size"
        v-model:checked="checked"
        v-model:show-search="showSearch"
        :exporter="exportAll"
        :columns="columns"
        @refresh="load"
      >
        <a-button v-perm="'scm:quotation:add'" type="primary" @click="form.openCreate()">
          <template #icon><PlusOutlined /></template>{{ $t('scm.quotation.add') }}
        </a-button>
        <span v-perm="'scm:quotation:remove'">
          <a-popconfirm
            :title="$t('scm.quotation.confirmBatchDelete', { n: selectedKeys.length })"
            :disabled="!selectedKeys.length"
            @confirm="remove(selectedKeys)"
          >
            <a-button danger :disabled="!selectedKeys.length">
              <template #icon><DeleteOutlined /></template>{{ $t('common.action.batchDelete') }}
            </a-button>
          </a-popconfirm>
        </span>
      </TableToolbar>

      <a-table
        row-key="id"
        :size="size"
        :columns="visibleColumns"
        :data-source="list"
        :loading="loading"
        :pagination="pagination"
        :row-selection="{ ...rowSelection, getCheckboxProps: (r) => ({ disabled: r.status !== QuotationStatus.DRAFT }) }"
        :scroll="{ x: scrollX + 32, y: '100%' }"
        @change="onTableChange"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'quoteNo'">
            <a @click="openDetail(record)">{{ record.quoteNo }}</a>
          </template>
          <template v-else-if="column.key === 'validTo'">
            {{ record.validTo || $t('scm.quotation.unlimited') }}
            <a-tag v-if="isExpired(record)" color="red" :bordered="false" class="tag-gap">{{ $t('scm.quotation.expired') }}</a-tag>
          </template>
          <template v-else-if="column.key === 'totalAmount'">
            {{ baseMoney.symbol }}{{ formatMoney(record.totalAmount) }}
            <div v-if="Number(record.wholeDiscount)" class="sub-text">{{ $t('scm.wholeDiscount.value', { amount: baseMoney.symbol + formatMoney(record.wholeDiscount) }) }}</div>
          </template>
          <template v-else-if="column.key === 'orderNo'">
            <a v-if="record.orderId" @click="router.push({ path: '/scm/sales', query: { id: record.orderId } })">{{ record.orderNo }}</a>
            <span v-else-if="record.lostReason" class="sub-text">{{ record.lostReason }}</span>
            <span v-else class="sub-text">-</span>
          </template>
          <template v-else-if="column.key === 'status'">
            <DictTag type="scm_quotation_status" :value="record.status" />
          </template>
          <template v-else-if="column.key === 'action'">
            <TableActions
              :actions="[
                { type: 'view', onClick: () => openDetail(record) },
                { type: 'edit', show: record.status === QuotationStatus.DRAFT, perm: 'scm:quotation:edit', onClick: () => form.openEdit(record) },
                { type: 'delete', show: record.status === QuotationStatus.DRAFT, perm: 'scm:quotation:remove', confirm: $t('scm.quotation.confirmDelete'), onClick: () => remove([record.id]) }
              ]"
            />
          </template>
        </template>
      </a-table>
    </a-card>

    <QuotationForm ref="form" @success="onSaved" />
    <QuotationDetail ref="detailRef" v-model:open="detailOpen" :quotation-id="detailId" @edit="onEditFromDetail" @changed="load" />
  </div>
</template>

<script setup>
import { baseMoney } from '@/utils/baseCurrency'
import { useQuickCreate } from '@/composables/useQuickCreate'
import { useI18n } from 'vue-i18n'
import { onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { message } from 'ant-design-vue'
import { DeleteOutlined, PlusOutlined } from '@ant-design/icons-vue'
import DictTag from '@/components/DictTag.vue'
import SearchForm from '@/components/SearchForm.vue'
import TableToolbar from '@/components/TableToolbar.vue'
import QuotationDetail from '@/components/scm/QuotationDetail.vue'
import QuotationForm from '@/components/scm/QuotationForm.vue'
import { deleteQuotation, pageQuotation } from '@/api/scm/sourcing'
import { useColumns } from '@/composables/useColumns'
import { useDict } from '@/composables/useDict'
import { useTable } from '@/composables/useTable'
import { toOptions } from '@/utils/dict'
import PartnerSelect from '@/components/scm/PartnerSelect.vue'
import { formatMoney } from '@/components/scm/scm'
import { today } from '@/components/wms/wms'

import { QuotationStatus } from '@/constants/enums'
import TableActions from '@/components/common/TableActions.vue'
import { actionColumn } from '@/components/common/tableActions'
const { t } = useI18n()

const dict = useDict('scm_quotation_status')

const columns = [
  { title: t('scm.quotation.quoteNo'), key: 'quoteNo', dataIndex: 'quoteNo', width: 180, sortable: true },
  { title: t('scm.quotation.customer'), dataIndex: 'customerName', width: 180, sortable: true, ellipsis: true },
  { title: t('scm.quotation.quoteDate'), dataIndex: 'quoteDate', width: 110, sortable: true },
  { title: t('scm.quotation.validTo'), key: 'validTo', dataIndex: 'validTo', width: 160, sortable: true },
  { title: t('common.field.status'), key: 'status', dataIndex: 'status', width: 100, sortable: true, dict: 'scm_quotation_status' },
  { title: t('scm.quotation.amount'), key: 'totalAmount', dataIndex: 'totalAmount', width: 130, sortable: true, align: 'right' },
  { title: t('scm.quotation.orderOrLost'), key: 'orderNo', dataIndex: 'orderNo', width: 200, sortable: true, ellipsis: true },
  { title: t('scm.quotation.preparedBy'), dataIndex: 'createByName', width: 110, sortable: true },
  { title: t('common.field.remark'), dataIndex: 'remark', width: 180, ellipsis: true },
  { title: t('common.field.createTime'), dataIndex: 'createTime', width: 170, sortable: true },
  actionColumn(3, [t('common.action.view')])
]
const showSearch = ref(true)

const emptyQuery = () => ({ keyword: undefined, customerId: undefined, status: undefined })
const query = reactive(emptyQuery())
const { list, loading, size, pagination, selectedKeys, rowSelection, load, search, onTableChange, exportAll, sorter } = useTable(
  pageQuotation,
  query
)
const { checked, visibleColumns, scrollX } = useColumns(columns, 'scm-quotation', { sorter })
const route = useRoute()
const router = useRouter()
onMounted(() => {
  load()
  // 从 CRM 客户、商机「新建报价」跳转过来时带入客户和商机
  const q = route.query
  if (q.create) {
    const num = (v) => (v == null || v === '' ? undefined : Number(v))
    form.value.openCreate({
      customerId: num(q.customerId),
      customerName: q.customerName || undefined,
      opportunityId: num(q.opportunityId)
    })
    router.replace({ query: {} })
  }
})

const isExpired = (r) => !!r.validTo && r.validTo < today() && [QuotationStatus.DRAFT, QuotationStatus.APPROVING, QuotationStatus.APPROVED].includes(r.status)

function resetQuery() {
  Object.assign(query, emptyQuery())
  search()
}

const form = ref()
const detailRef = ref()
const detailOpen = ref(false)
const detailId = ref()

function openDetail(record) {
  detailId.value = record.id
  detailOpen.value = true
}

function onEditFromDetail(record) {
  form.value.openEdit(record)
}

/** 保存后打开详情，方便接着提交审批 */
function onSaved(id) {
  load()
  // 从详情进入的编辑：返回详情并刷新
  if (detailOpen.value && (!id || id === detailId.value)) detailRef.value?.reload()
  else if (id) openDetail({ id })
}

async function remove(ids) {
  await deleteQuotation(ids)
  message.success(t('common.msg.deleteSuccess'))
  selectedKeys.value = selectedKeys.value.filter((k) => !ids.includes(k))
  load()
}

useQuickCreate(`scm:quotation:add`, () => form.value.openCreate())
</script>

<style scoped>
.sub-text {
  color: var(--app-text-3);
  font-size: 12px;
}
.tag-gap {
  margin-left: 4px;
}
</style>
