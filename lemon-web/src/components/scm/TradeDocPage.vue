<template>
  <div class="table-page">
    <a-card v-show="showSearch" :bordered="false" class="page-card">
      <SearchForm :model="query" @search="activeSearch" @reset="resetQuery">
        <a-form-item :label="$t('scm.trade.docNo')" name="docNo">
          <a-input v-model:value="query.docNo" :placeholder="$t('scm.trade.inputDocNo')" allow-clear />
        </a-form-item>
        <a-form-item :label="$t('scm.trade.orderNo')" name="orderNo">
          <a-input v-model:value="query.orderNo" :placeholder="$t('scm.trade.inputOrderNo')" allow-clear />
        </a-form-item>
        <a-form-item :label="orderConf.partnerLabel" name="partnerId">
          <PartnerSelect v-model:value="query.partnerId" :type="orderConf.partner" :placeholder="$t('common.placeholder.all')" allow-clear />
        </a-form-item>
        <a-form-item :label="$t('scm.trade.warehouse')" name="warehouseId">
          <WarehouseSelect v-model:value="query.warehouseId" :placeholder="$t('common.placeholder.all')" />
        </a-form-item>
        <a-form-item :label="$t('scm.trade.bizDate')" name="range">
          <a-range-picker v-model:value="query.range" value-format="YYYY-MM-DD" style="width: 100%" />
        </a-form-item>
      </SearchForm>
    </a-card>

    <a-card :bordered="false" class="page-card table-card">
      <!-- 业务参数「进销存单据先存草稿」开启或有草稿时显示「单据」「草稿」页签，否则只有单据列表（不显示页签栏） -->
      <a-tabs v-model:active-key="tab" :class="{ 'no-tab-bar': !showTabs }" @change="onTab">
        <a-tab-pane key="doc" :tab="$t('scm.trade.tabDocs')">
          <TableToolbar
            :exporter="exportAll"
            v-model:size="size"
            v-model:checked="checked"
            v-model:show-search="showSearch"
            :columns="columns"
            @refresh="load"
          >
            <a-button v-perm="`scm:${kind}:add`" type="primary" @click="tradeForm.openCreate()">
              <template #icon><PlusOutlined /></template>{{ $t('scm.trade.addKind', { kind: conf.label }) }}
            </a-button>
            <a-button v-if="canCheckout" @click="tradeForm.openCreate(null, true)">{{ t('fin.pos.title') }}</a-button>
          </TableToolbar>

          <a-table
            row-key="id"
            :size="size"
            :columns="visibleColumns"
            :data-source="list"
            :loading="loading"
            :pagination="pagination"
            :scroll="{ x: scrollX, y: '100%' }"
            @change="onTableChange"
          >
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'docNo'">
                <a @click="openDetail(record)">{{ record.docNo }}</a>
              </template>
              <template v-else-if="column.key === 'orderNo'">
                <a-tag v-if="record.orderSource === OrderSource.DIRECT" color="blue" :bordered="false">{{ $t('scm.trade.direct') }}</a-tag>
                <span v-else>{{ record.orderNo }}</span>
              </template>
              <template v-else-if="column.key === 'warehouse'">
                <WarehouseNames :name="record.warehouseName" :names="record.warehouseNames" />
              </template>
              <template v-else-if="column.key === 'partner'">
                <div>{{ record.partnerName }}</div>
                <div class="sub-text">{{ record.partnerCode }}</div>
              </template>
              <template v-else-if="column.key === 'totalQty'">{{ formatQty(record.totalQty) }}</template>
              <template v-else-if="column.key === 'discount'">
                <span v-if="tradeDiscount(record)">{{ baseMoney.symbol }}{{ formatMoney(tradeDiscount(record)) }}</span>
              </template>
              <template v-else-if="column.key === 'discountRatio'">
                <span v-if="discountRatio(tradeDiscount(record), record.totalAmount) != null">{{ discountRatio(tradeDiscount(record), record.totalAmount) }}%</span>
              </template>
              <template v-else-if="column.key === 'totalWeight'">
                <span v-if="Number(record.totalWeight)">{{ formatWeight(record.totalWeight) }}</span>
              </template>
              <template v-else-if="column.key === 'totalAmount'">
                {{ baseMoney.symbol }}{{ formatMoney(record.totalAmount) }}
                <div v-if="Number(record.discountAmount)" class="sub-text">{{ $t('scm.wholeDiscount.value', { amount: baseMoney.symbol + formatMoney(record.discountAmount) }) }}</div>
                <div v-if="Number(record.freight)" class="sub-text">{{ $t('scm.freight.value', { amount: baseMoney.symbol + formatMoney(record.freight) }) }}</div>
              </template>
              <template v-else-if="column.key === 'action'">
                <TableActions
                  :actions="[
                    { type: 'view', onClick: () => openDetail(record) },
                    { key: 'ship', label: $t('scm.trade.ship'), icon: CarOutlined, show: kind === 'salesOut', perm: 'scm:shipment:add', onClick: () => createShipment(record) }
                  ]"
                />
              </template>
            </template>
          </a-table>
        </a-tab-pane>
        <a-tab-pane key="draft" :tab="draftTotal ? $t('scm.trade.tabDraftsN', { n: draftTotal }) : $t('scm.trade.tabDrafts')">
          <TradeDraftTable
            ref="draftTable"
            v-model:show-search="showSearch"
            :kind="kind"
            :query="query"
            @edit="(r) => tradeForm.openDraft(r)"
            @changed="onDraftChanged"
          >
            <template #toolbar>
              <a-button v-perm="`scm:${kind}:add`" type="primary" @click="tradeForm.openCreate()">
                <template #icon><PlusOutlined /></template>{{ $t('scm.trade.addKind', { kind: conf.label }) }}
              </a-button>
            </template>
          </TradeDraftTable>
        </a-tab-pane>
      </a-tabs>
    </a-card>

    <TradeDocForm ref="tradeForm" :kind="kind" @success="onSaved" />
    <TradeDocDetail v-model:open="detailOpen" :kind="kind" :doc-id="detailId" />
  </div>
</template>

<script setup>
import { baseMoney } from '@/utils/baseCurrency'
import { useQuickCreate } from '@/composables/useQuickCreate'
import { useUserStore } from '@/store/user'
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { CarOutlined, PlusOutlined } from '@ant-design/icons-vue'
import SearchForm from '@/components/SearchForm.vue'
import TableToolbar from '@/components/TableToolbar.vue'
import WarehouseSelect from '@/components/wms/WarehouseSelect.vue'
import WarehouseNames from '@/components/wms/WarehouseNames.vue'
import PartnerSelect from './PartnerSelect.vue'
import TradeDocDetail from './TradeDocDetail.vue'
import TradeDocForm from './TradeDocForm.vue'
import TradeDraftTable from './TradeDraftTable.vue'
import { pageTrade, pageTradeDraft } from '@/api/scm/trade'
import { useBizRules } from '@/composables/useBizRules'
import { useColumns } from '@/composables/useColumns'
import TableActions from '@/components/common/TableActions.vue'
import { actionColumn } from '@/components/common/tableActions'
import { useTable } from '@/composables/useTable'
import { formatQty, warehouseText } from '@/components/wms/wms'
import { ORDER_KINDS, TRADE_KINDS, discountRatio, formatMoney, tradeDiscount } from './scm'
import { formatWeight } from './lineDiscount'
import { useI18n } from 'vue-i18n'
import { OrderSource } from '@/constants/enums'

/**
 * 采购入库 / 采购退货 / 销售出库 / 销售退货列表页，四个页面共用。
 * 业务参数「进销存单据先存草稿」（scm.tradeDoc.draft）开启或还有草稿时显示「草稿」页签（?tab=draft 直接打开，如首页待办）
 */
const props = defineProps({
  kind: { type: String, required: true }
})

const { t } = useI18n()
const route = useRoute()
const router = useRouter()
const conf = TRADE_KINDS[props.kind]
const orderConf = ORDER_KINDS[conf.orderKind]

// 导出（exportValue）：往来单位为「编码 名称」，金额、数量为原始数值，见 useTable
const columns = [
  { title: t('scm.trade.docNo'), key: 'docNo', width: 170, sortable: true },
  {
    title: t('scm.trade.orderNo'),
    key: 'orderNo',
    width: 170, sortable: true,
    exportValue: (r) => (r.orderSource === OrderSource.DIRECT ? t('scm.trade.direct') : r.orderNo || '')
  },
  { title: orderConf.partnerLabel, key: 'partner', width: 200, sortable: true, sortField: 'partnerName', exportValue: (r) => [r.partnerCode, r.partnerName].filter(Boolean).join(' ') },
  { title: t('scm.trade.warehouse'), key: 'warehouse', width: 130, exportValue: warehouseText },
  { title: t('scm.trade.bizDate'), dataIndex: 'bizDate', width: 120, sortable: true },
  { title: t('common.field.quantity'), key: 'totalQty', width: 100, sortable: true, align: 'right' },
  {
    title: t('scm.trade.totalAmount'),
    key: 'totalAmount',
    width: 140, sortable: true,
    align: 'right',
    exportColumns: [
      { title: t('scm.trade.totalAmount'), dataIndex: 'totalAmount' },
      { title: t('scm.wholeDiscount.label'), exportValue: (r) => (Number(r.discountAmount) ? Number(r.discountAmount) : '') },
      { title: t('scm.freight.label'), exportValue: (r) => (Number(r.freight) ? Number(r.freight) : '') }
    ]
  },
  // 折扣金额 = 行折扣 + 本单分摊的整单优惠，折扣比例 = 折扣金额 / 折前合计（issue #160）
  { title: t('scm.lineDiscount.discountAmount'), key: 'discount', width: 120, align: 'right', sortable: true, exportValue: (r) => tradeDiscount(r) || '' },
  {
    title: t('scm.lineDiscount.discountRatio'),
    key: 'discountRatio',
    width: 100,
    align: 'right',
    exportValue: (r) => discountRatio(tradeDiscount(r), r.totalAmount) ?? ''
  },
  { title: t('scm.weight.totalTitle'), key: 'totalWeight', width: 110, align: 'right', sortable: true, exportValue: (r) => Number(r.totalWeight) || '' },
  { title: t('scm.trade.wmsDocNo'), dataIndex: 'wmsDocNo', width: 170, sortable: true },
  { title: t('scm.trade.createBy'), dataIndex: 'createByName', width: 120, sortable: true },
  { title: t('common.field.createTime'), dataIndex: 'createTime', width: 170, sortable: true },
  actionColumn(props.kind === 'salesOut' ? 2 : 1, [t('common.action.view')])
]
const showSearch = ref(true)

const emptyQuery = () => ({ docNo: undefined, orderNo: undefined, partnerId: undefined, warehouseId: undefined, range: undefined })
const query = reactive(emptyQuery())
const { list, loading, size, pagination, load, search, onTableChange, exportAll, sorter } = useTable((params) => pageTrade(props.kind, params), query, {
  params: ({ range, ...rest }) => ({ ...rest, beginDate: range?.[0], endDate: range?.[1] })
})
const { checked, visibleColumns, scrollX } = useColumns(columns, `scm-${props.kind}`, { sorter })

// ---------------------------------------------------------------- 草稿
const { rules: bizRules } = useBizRules({
  'scm.tradeDoc.draft': false, 'scm.directDoc.enabled': true, 'fin.settlement.draft': false
})
const user = useUserStore()
const canCheckout = computed(() => props.kind === 'salesOut' && bizRules['scm.directDoc.enabled']
  && ['scm:salesOut:add', 'fin:receipt:list', 'fin:receipt:add'].every((perm) => user.hasPerm(perm))
  && (!bizRules['scm.tradeDoc.draft'] || user.hasPerm('scm:salesOut:post'))
  && (!bizRules['fin.settlement.draft'] || user.hasPerm('fin:receipt:confirm')))
const tab = ref(route.query.tab === 'draft' ? 'draft' : 'doc')
const draftTable = ref()
const draftTotal = ref(0)
const showTabs = computed(() => bizRules['scm.tradeDoc.draft'] === true || draftTotal.value > 0 || tab.value === 'draft')
const loadDraftTotal = async () => (draftTotal.value = (await pageTradeDraft(props.kind, { current: 1, size: 1 }).catch(() => ({ total: 0 }))).total)
const activeSearch = () => (tab.value === 'draft' ? draftTable.value?.search() : search())

function onTab(key) {
  // 切换后按当前查询条件刷新（另一个页签中可能已审核或新增了单据）
  key === 'draft' ? draftTable.value?.load() : load()
}

/** 表单保存后：审核的刷新单据列表，草稿刷新草稿列表和数量 */
function onSaved({ posted } = {}) {
  posted ? load() : (tab.value = 'draft')
  draftTable.value?.load()
  loadDraftTotal()
}

function onDraftChanged({ posted }) {
  loadDraftTotal()
  if (posted) load()
}

function resetQuery() {
  Object.assign(query, emptyQuery())
  activeSearch()
}

onMounted(() => {
  load()
  loadDraftTotal()
  // 从发货通知等跳转过来时（?id=单据ID）直接打开单据详情
  const id = Number(route.query.id)
  if (id) {
    openDetail({ id })
    router.replace({ query: {} })
  }
})

const tradeForm = ref()
const detailOpen = ref(false)
const detailId = ref()
function openDetail(record) {
  detailId.value = record.id
  detailOpen.value = true
}

const createShipment = (record) => router.push({ path: '/scm/shipment', query: { tradeDocId: record.id } })

useQuickCreate(`scm:${props.kind}:add`, () => tradeForm.value.openCreate())
</script>

<style scoped>
.no-tab-bar :deep(> .ant-tabs-nav) {
  display: none;
}
.sub-text {
  color: var(--app-text-3);
  font-size: 12px;
}
</style>
