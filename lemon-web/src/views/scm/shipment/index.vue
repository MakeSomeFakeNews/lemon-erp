<template>
  <div class="table-page">
    <a-card v-show="showSearch" :bordered="false" class="page-card">
      <SearchForm :model="query" @search="search" @reset="resetQuery">
        <a-form-item :label="$t('scm.shipment.no')" name="keyword">
          <a-input v-model:value="query.keyword" :placeholder="$t('scm.shipment.keywordPh')" allow-clear />
        </a-form-item>
        <a-form-item :label="$t('scm.shipment.customer')" name="customerId">
          <PartnerSelect v-model:value="query.customerId" type="customer" :placeholder="$t('common.placeholder.all')" allow-clear />
        </a-form-item>
        <a-form-item :label="$t('common.field.status')" name="status">
          <a-select v-model:value="query.status" :placeholder="$t('common.placeholder.all')" allow-clear :options="toOptions(dict.scm_shipment_status)" />
        </a-form-item>
        <a-form-item :label="$t('scm.shipment.carrier')" name="carrier">
          <a-select v-model:value="query.carrier" :placeholder="$t('common.placeholder.all')" allow-clear :options="toOptions(dict.scm_carrier)" />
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
        <a-button v-perm="'scm:shipment:add'" type="primary" @click="drawer.openCreate()">
          <template #icon><PlusOutlined /></template>{{ $t('scm.shipment.add') }}
        </a-button>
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
          <template v-if="column.key === 'shipNo'">
            <a @click="openDetail(record)">{{ record.shipNo }}</a>
          </template>
          <template v-else-if="column.key === 'source'">
            <div>{{ record.tradeDocNo }}</div>
            <div class="sub-text">{{ record.orderNo }}</div>
          </template>
          <template v-else-if="column.key === 'carrier'">
            <DictTag type="scm_carrier" :value="record.carrier" />
            <div class="sub-text">{{ record.trackingNo || (record.carrier === SELF_CARRIER ? '-' : $t('scm.shipment.noTrackingNo')) }}</div>
          </template>
          <template v-else-if="column.key === 'receiver'">
            <div>{{ record.receiver || '-' }} {{ record.phone }}</div>
            <div class="sub-text ellipsis" :title="record.address">{{ record.address }}</div>
          </template>
          <template v-else-if="column.key === 'freight'">
            {{ record.freight != null ? baseMoney.symbol + formatMoney(record.freight) : '-' }}
            <div v-if="record.freight != null && record.freightBearer === FreightBearer.CUSTOMER" class="sub-text">{{ $t('scm.shipment.customerBears') }}</div>
          </template>
          <template v-else-if="column.key === 'status'">
            <DictTag type="scm_shipment_status" :value="record.status" />
          </template>
          <template v-else-if="column.key === 'dates'">
            <div>{{ $t('scm.shipment.shipShort', { date: record.shipDate || '-' }) }}</div>
            <div class="sub-text">{{ $t('scm.shipment.signShort', { date: record.signDate || '-' }) }}</div>
          </template>
          <template v-else-if="column.key === 'action'">
            <TableActions
              :actions="[
                { type: 'view', onClick: () => openDetail(record) },
                { type: 'edit', show: record.status !== ShipmentStatus.SIGNED, perm: 'scm:shipment:edit', onClick: () => drawer.openEdit(record) },
                {
                  type: 'delete',
                  show: record.status === ShipmentStatus.PENDING,
                  perm: 'scm:shipment:remove',
                  confirm: $t('scm.shipment.confirmDelete', { no: record.shipNo }),
                  onClick: () => remove(record.id)
                }
              ]"
            />
          </template>
        </template>
      </a-table>
    </a-card>

    <!-- 新增 / 编辑 -->
    <FormDrawer :drawer="drawer" :create-title="$t('scm.shipment.add')" :edit-title="$t('scm.shipment.edit')">
      <a-form ref="formRef" :model="form" :rules="rules" layout="vertical">
        <a-row :gutter="16">
          <a-col :span="24">
            <a-form-item :label="$t('scm.shipment.salesOutDoc')" name="tradeDocId">
              <a-select
                v-model:value="form.tradeDocId"
                show-search
                :filter-option="false"
                :options="docOptions"
                :loading="docLoading"
                :disabled="drawer.isEdit.value"
                :placeholder="$t('scm.shipment.searchDocNo')"
                @search="searchDocs"
                @focus="() => !docs.length && searchDocs('')"
                @change="onDocSelect"
              />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="12">
            <a-form-item :label="$t('scm.shipment.carrier')" name="carrier">
              <a-select v-model:value="form.carrier" :options="toOptions(dict.scm_carrier)" :placeholder="$t('scm.shipment.selectCarrier')" />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="12">
            <a-form-item :label="$t('scm.shipment.trackingNo')" name="trackingNo" :required="editRequiresTracking">
              <a-input v-model:value="form.trackingNo" :maxlength="64" :placeholder="$t(form.carrier === SELF_CARRIER ? 'scm.trade.optional' : 'scm.shipment.requiredOnShip')" />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="12">
            <a-form-item :label="$t('scm.shipment.receiver')" name="receiver">
              <a-input v-model:value="form.receiver" :maxlength="64" />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="12">
            <a-form-item :label="$t('scm.shipment.phone')" name="phone">
              <a-input v-model:value="form.phone" :maxlength="32" />
            </a-form-item>
          </a-col>
          <a-col :span="24">
            <a-form-item :label="$t('scm.shipment.address')" name="address">
              <a-input v-model:value="form.address" :maxlength="255" />
            </a-form-item>
          </a-col>
          <a-col v-if="form.freightOnDoc" :span="24">
            <a-alert type="info" show-icon :message="$t('scm.freight.onDocHint', { no: form.tradeDocNo || '' })" class="on-doc" />
          </a-col>
          <a-col :xs="24" :sm="12">
            <a-form-item :label="$t('scm.shipment.freight')" name="freight">
              <a-input-number v-model:value="form.freight" :min="0" :precision="2" :prefix="baseMoney.symbol" class="full" :disabled="billed" />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="12">
            <a-form-item :label="$t('scm.shipment.freightBearer')" name="freightBearer" :extra="bearerExtra">
              <a-radio-group v-model:value="form.freightBearer" :options="bearerOptions" :disabled="billed" />
            </a-form-item>
          </a-col>
          <a-col v-if="form.freight > 0" :xs="24" :sm="12">
            <a-form-item :label="$t('scm.freight.settle')" name="freightSettle">
              <a-radio-group v-model:value="settlement" :options="toOptions(dict.scm_freight_settle)" option-type="button" :disabled="billed" />
            </a-form-item>
          </a-col>
          <a-col v-if="form.freight > 0 && form.freightSettle === FreightSettle.CASH" :xs="24" :sm="12">
            <a-form-item :label="$t('scm.freight.account')" name="freightAccountId" :rules="[{ required: true, message: $t('scm.freight.selectAccount') }]">
              <CashAccountSelect v-model:value="form.freightAccountId" :placeholder="$t('scm.freight.selectAccount')" :disabled="billed" />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="12">
            <a-form-item
              :label="$t('scm.shipment.carrierSupplier')"
              name="carrierSupplierId"
              :required="carrierRequired"
              :extra="form.freightSettle === FreightSettle.CASH || form.freightOnDoc ? undefined : $t('scm.shipment.carrierSupplierExtra')"
            >
              <PartnerSelect
                v-model:value="form.carrierSupplierId"
                type="supplier"
                carrier
                :label="[form.carrierSupplierCode, form.carrierSupplierName].filter(Boolean).join(' ') || undefined"
                allow-clear
                :placeholder="carrierRequired ? $t('scm.freight.selectCarrier') : $t('scm.freight.carrierOptional')"
                :disabled="billed"
              />
            </a-form-item>
          </a-col>
          <a-col :span="24">
            <a-form-item :label="$t('common.field.remark')" name="remark">
              <a-textarea v-model:value="form.remark" :rows="2" :maxlength="255" />
            </a-form-item>
          </a-col>
        </a-row>
      </a-form>
    </FormDrawer>

    <!-- 详情与物流跟踪 -->
    <SubPage :open="detailOpen" :title="detail ? `${$t('scm.shipment.title')} ${detail.shipNo}` : $t('scm.shipment.title')" width="min(720px, 100vw)" @close="detailOpen = false">
      <template #extra>
        <DictTag v-if="detail" type="scm_shipment_status" :value="detail.status" />
      </template>
      <a-spin :spinning="detailLoading">
        <template v-if="detail">
          <a-descriptions :column="{ xs: 1, sm: 2 }" size="small" class="doc-desc">
            <a-descriptions-item :label="$t('scm.shipment.outDoc')">{{ detail.tradeDocNo }}</a-descriptions-item>
            <a-descriptions-item :label="$t('scm.shipment.orderNo')">{{ detail.orderNo }}</a-descriptions-item>
            <a-descriptions-item :label="$t('scm.shipment.customer')">{{ detail.customerName }}</a-descriptions-item>
            <a-descriptions-item :label="$t('scm.shipment.carrier')"><DictTag type="scm_carrier" :value="detail.carrier" /></a-descriptions-item>
            <a-descriptions-item :label="$t('scm.shipment.trackingNo')">{{ detail.trackingNo || '-' }}</a-descriptions-item>
            <a-descriptions-item :label="$t('scm.shipment.freight')">
              {{ detail.freight != null ? baseMoney.symbol + formatMoney(detail.freight) : '-' }}
              <DictTag v-if="detail.freightSettle && detail.freight > 0" type="scm_freight_settle" :value="detail.freightSettle" />
              <span v-if="detail.carrierSupplierName && !detail.freightOnDoc" class="sub-text">{{ detail.freightBillId ? $t('scm.shipment.supplierBilled', { name: detail.carrierSupplierName }) : $t('scm.shipment.supplierParen', { name: detail.carrierSupplierName }) }}</span>
              <div v-if="detail.freight != null" class="sub-text">
                <template v-if="detail.freightOnDoc">{{ $t('scm.freight.onDocHint', { no: detail.tradeDocNo }) }}</template>
                <template v-else>
                  <DictTag type="scm_freight_bearer" :value="detail.freightBearer" />
                  {{ freightHint(detail) }}
                  <div v-if="detail.freightIoId">
                    <router-link v-if="userStore.hasPerm('fin:io:list')" :to="{ path: '/fin/income-expense', query: { id: detail.freightIoId } }">
                      {{ $t('scm.freight.ioDoc') }}
                    </router-link>
                    <span v-else>{{ $t('scm.freight.ioDoc') }}</span>
                  </div>
                </template>
              </div>
            </a-descriptions-item>
            <a-descriptions-item :label="$t('scm.shipment.receiver')">{{ detail.receiver || '-' }} {{ detail.phone }}</a-descriptions-item>
            <a-descriptions-item :label="$t('scm.shipment.shipSign')">{{ detail.shipDate || '-' }} / {{ detail.signDate || '-' }}</a-descriptions-item>
            <a-descriptions-item :label="$t('scm.shipment.address')">{{ detail.address || '-' }}</a-descriptions-item>
          </a-descriptions>
          <div class="section-title">
            {{ $t('scm.shipment.tracks') }}
            <a-button v-if="canTrack && inTransit" type="link" size="small" @click="openAction('track')">
              <template #icon><PlusOutlined /></template>{{ $t('scm.shipment.addTrackTitle') }}
            </a-button>
          </div>
          <a-timeline class="timeline">
            <a-timeline-item v-for="t in detail.tracks" :key="t.id" :color="trackColor(t.status)">
              <div>{{ t.content }}</div>
              <div class="sub-text">{{ t.trackTime }} · {{ t.createByName || '-' }}</div>
            </a-timeline-item>
          </a-timeline>
        </template>
      </a-spin>
      <template #footer>
        <ShipmentReceipt
          v-if="detail?.status === ShipmentStatus.SIGNED && userStore.hasPerm('fin:receipt:add')"
          :key="detail.id" :shipment="detail"
        />
        <div v-if="canTrack" class="drawer-footer">
          <a-button v-if="inTransit" @click="openAction('track')">
            <template #icon><MessageOutlined /></template>{{ $t('scm.shipment.addTrack') }}
          </a-button>
          <a-button v-if="detail.status === ShipmentStatus.SHIPPED" danger @click="openAction('exception')">
            <template #icon><WarningOutlined /></template>{{ $t('scm.shipment.markException') }}
          </a-button>
          <a-button v-if="[ShipmentStatus.PENDING, ShipmentStatus.EXCEPTION].includes(detail.status)" type="primary" @click="openAction('ship')">
            <template #icon><CarOutlined /></template>{{ detail.status === ShipmentStatus.PENDING ? $t('scm.shipment.ship') : $t('scm.shipment.continue') }}
          </a-button>
          <a-button v-if="inTransit" type="primary" @click="openAction('sign')">
            <template #icon><CheckOutlined /></template>{{ $t('scm.shipment.sign') }}
          </a-button>
        </div>
      </template>
    </SubPage>

    <a-modal v-model:open="action.open" :title="ACTIONS[action.type]?.title" :confirm-loading="action.saving" @ok="submitAction">
      <a-form layout="vertical">
        <a-form-item v-if="action.type === 'ship'" :label="$t('scm.shipment.trackingNo')" :required="detail?.carrier !== SELF_CARRIER">
          <a-input v-model:value="action.trackingNo" :maxlength="64" :placeholder="detail?.carrier === SELF_CARRIER ? $t('scm.trade.optional') : undefined" />
        </a-form-item>
        <a-form-item v-if="['ship', 'sign'].includes(action.type)" :label="action.type === 'ship' ? $t('scm.shipment.shipDate') : $t('scm.shipment.signDate')">
          <a-date-picker v-model:value="action.date" value-format="YYYY-MM-DD" class="full" />
        </a-form-item>
        <a-form-item :label="ACTIONS[action.type]?.contentLabel" :required="['track', 'exception'].includes(action.type)">
          <a-textarea v-model:value="action.content" :rows="3" :maxlength="255" :placeholder="ACTIONS[action.type]?.placeholder" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup>
import ShipmentReceipt from './ShipmentReceipt.vue'
import { baseMoney } from '@/utils/baseCurrency'
import SubPage from '@/components/SubPage.vue'
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { useRouteOpen } from '@/composables/useRouteOpen'
import { message } from 'ant-design-vue'
import {
  CarOutlined,
  CheckOutlined,
  MessageOutlined,
  PlusOutlined,
  WarningOutlined
} from '@ant-design/icons-vue'
import DictTag from '@/components/DictTag.vue'
import FormDrawer from '@/components/FormDrawer.vue'
import SearchForm from '@/components/SearchForm.vue'
import TableToolbar from '@/components/TableToolbar.vue'
import CashAccountSelect from '@/components/fin/CashAccountSelect.vue'
import PartnerSelect from '@/components/scm/PartnerSelect.vue'
import { partnerOptions } from '@/api/scm/partner'
import { addShipment, deleteShipment, getShipment, pageShipment, shipmentAction, updateShipment } from '@/api/scm/shipment'
import { pageTrade } from '@/api/scm/trade'
import { useColumns } from '@/composables/useColumns'
import { useDict } from '@/composables/useDict'
import { useFormDrawer } from '@/composables/useFormDrawer'
import { useTable } from '@/composables/useTable'
import { useUserStore } from '@/store/user'
import { toOptions } from '@/utils/dict'
import { formatMoney } from '@/components/scm/scm'
import { today } from '@/components/wms/wms'
import { useI18n } from 'vue-i18n'
import { useAction } from '@/composables/useAction'

import { FreightBearer, FreightSettle, ShipmentStatus } from '@/constants/enums'
import TableActions from '@/components/common/TableActions.vue'
import { actionColumn } from '@/components/common/tableActions'
const { t } = useI18n()
const route = useRoute()
const userStore = useUserStore()
const dict = useDict('scm_shipment_status', 'scm_carrier', 'scm_freight_bearer', 'scm_freight_settle')

const columns = [
  { title: t('scm.shipment.shipNo'), key: 'shipNo', width: 170 },
  { title: t('common.field.status'), key: 'status', width: 100, dict: 'scm_shipment_status' },
  { title: t('scm.shipment.source'), key: 'source', width: 180 },
  { title: t('scm.shipment.customer'), dataIndex: 'customerName', width: 180, ellipsis: true },
  { title: t('scm.shipment.carrierTracking'), key: 'carrier', width: 180, dict: 'scm_carrier' },
  { title: t('scm.shipment.receiverInfo'), key: 'receiver', width: 220 },
  { title: t('scm.shipment.freight'), key: 'freight', width: 100, align: 'right' },
  { title: t('scm.shipment.shipSign'), key: 'dates', width: 150 },
  { title: t('common.field.createTime'), dataIndex: 'createTime', width: 170 },
  actionColumn(3, [t('common.action.view')])
]
const { checked, visibleColumns, scrollX } = useColumns(columns, 'scm-shipment')
const showSearch = ref(true)

const emptyQuery = () => ({ keyword: undefined, customerId: undefined, status: undefined, carrier: undefined })
const query = reactive(emptyQuery())
const { list, loading, size, pagination, load, search, onTableChange, exportAll } = useTable(pageShipment, query)

function resetQuery() {
  Object.assign(query, emptyQuery())
  search()
}

// ---------------------------------------------------------------- 新增 / 编辑
const SELF_CARRIER = 'SELF'
const editRequiresTracking = computed(() => form.value.carrier !== SELF_CARRIER &&
  [ShipmentStatus.SHIPPED, ShipmentStatus.EXCEPTION].includes(form.value.status))
const rules = {
  tradeDocId: [{ required: true, message: t('scm.shipment.selectDoc') }],
  carrier: [{ required: true, message: t('scm.shipment.selectCarrier') }],
  carrierSupplierId: [
    {
      validator: (_rule, value) =>
        carrierRequired.value && !value ? Promise.reject(t('scm.freight.selectCarrier')) : Promise.resolve()
    }
  ]
}
const drawer = useFormDrawer({
  emptyForm: () => ({
    id: undefined,
    tradeDocId: undefined,
    carrier: undefined,
    trackingNo: '',
    freight: undefined,
    freightSettle: undefined,
    freightAccountId: undefined,
    freightBearer: FreightBearer.COMPANY,
    carrierSupplierId: undefined,
    freightOnDoc: false,
    receiver: '',
    phone: '',
    address: '',
    remark: ''
  }),
  fetch: async (record) => {
    const s = await getShipment(record.id)
    docs.value = [{ id: s.tradeDocId, docNo: s.tradeDocNo, partnerName: s.customerName }]
    return s
  },
  create: addShipment,
  update: updateShipment,
  toPayload: ({ tradeDocId, carrier, trackingNo, freight, freightBearer, freightSettle, freightAccountId, carrierSupplierId, receiver, phone, address, remark }) => ({
    tradeDocId,
    carrier,
    trackingNo,
    freight: freight ?? null,
    freightSettle: resolveSettlement(freightSettle, freight, carrierSupplierId) ?? null,
    freightAccountId: freight > 0 && freightSettle === FreightSettle.CASH ? freightAccountId : null,
    freightBearer: freightBearer || FreightBearer.COMPANY,
    carrierSupplierId: carrierSupplierId ?? null,
    receiver,
    phone,
    address,
    remark
  }),
  onSuccess: load
})
const { formRef, form } = drawer
// 只对本次发运的有偿承运自动带出月结。清空供应商时撤销自动值，保留用户或出库单的明确选择。
function resolveSettlement(method, freight, supplierId) {
  return method ?? (freight > 0 && supplierId ? FreightSettle.MONTHLY : undefined)
}
const settlement = computed({
  get() {
    const f = form.value
    return f.freightOnDoc ? f.freightSettle : resolveSettlement(f.freightSettle, f.freight, f.carrierSupplierId)
  },
  set(value) {
    form.value.freightSettle = value
  }
})
/** 已生成运费单据后，或运费已在销售出库单登记（issue #72，带出只读），运费、承担方、承运商不能再改 */
const billed = computed(() => !!(form.value.freightIoId || form.value.freightBillId || form.value.freightArBillId || form.value.freightOnDoc))
/** 运费承担：本公司承担（销售费用）/ 客户承担（代垫，计入客户应收），供应商代垫只用于采购入库 */
const bearerOptions = computed(() =>
  toOptions(dict.scm_freight_bearer).filter((d) => d.value === FreightBearer.COMPANY || d.value === FreightBearer.CUSTOMER)
)
const carrierRequired = computed(() => {
  const f = form.value
  return !billed.value && f.freight > 0 && settlement.value !== FreightSettle.CASH &&
    (settlement.value === FreightSettle.MONTHLY || f.freightBearer === FreightBearer.CUSTOMER)
})
watch(carrierRequired, (required) => {
  if (!required) formRef.value?.clearValidate('carrierSupplierId')
})
function freightHint(f) {
  const customer = f.freightBearer === FreightBearer.CUSTOMER
  if (f.freightSettle === FreightSettle.CASH) return t(customer ? 'scm.freight.shipmentAdvance' : 'scm.freight.shipmentCash')
  if (customer) return t(f.freightArBillId ? 'scm.shipment.customerBilled' : 'scm.shipment.customerHint')
  return t('scm.shipment.companyHint')
}
const bearerExtra = computed(() => form.value.freightOnDoc ? undefined : freightHint(form.value))

const docs = ref([])
const docLoading = ref(false)
const docOptions = computed(() => docs.value.map((d) => ({ value: d.id, label: `${d.docNo}　${d.partnerName}` })))
let timer
function searchDocs(docNo) {
  clearTimeout(timer)
  timer = setTimeout(async () => {
    docLoading.value = true
    try {
      docs.value = (await pageTrade('salesOut', { docNo: docNo || undefined, current: 1, size: 50 })).records
    } finally {
      docLoading.value = false
    }
  }, 200)
}

/** 选择出库单后带出客户的联系人、电话、地址；出库单已登记运费时带出运费（只读，发货时不再生成运费单据） */
async function onDocSelect(id) {
  const doc = docs.value.find((d) => d.id === id)
  if (!doc) return
  const onDoc = Number(doc.freight) > 0
  Object.assign(form.value, {
    freightOnDoc: onDoc,
    tradeDocNo: doc.docNo,
    freight: onDoc ? Number(doc.freight) : undefined,
    freightBearer: doc.freightBearer || FreightBearer.COMPANY,
    freightSettle: doc.freightSettle || undefined,
    freightAccountId: doc.freightAccountId || undefined,
    carrierSupplierId: doc.carrierSupplierId || undefined,
    carrierSupplierName: doc.carrierSupplierName,
    carrierSupplierCode: ''
  })
  const customers = await partnerOptions('customer', doc.partnerCode)
  const c = customers.find((p) => p.code === doc.partnerCode)
  if (c) Object.assign(form.value, { receiver: c.contact || '', phone: c.phone || '', address: c.address || '' })
}

onMounted(async () => {
  await load()
  // 从销售出库单跳转过来：直接新建该出库单的发运单
  const tradeDocId = Number(route.query.tradeDocId)
  if (tradeDocId) {
    await drawer.openCreate()
    docs.value = (await pageTrade('salesOut', { current: 1, size: 50 })).records
    if (docs.value.some((d) => d.id === tradeDocId)) {
      form.value.tradeDocId = tradeDocId
      await onDocSelect(tradeDocId)
    }
  }
})

const remove = useAction(deleteShipment, { successKey: 'common.msg.deleteSuccess', reload: () => load() })

// ---------------------------------------------------------------- 详情与跟踪
const detailOpen = ref(false)
const detailLoading = ref(false)
const detail = ref()
const inTransit = computed(() => [ShipmentStatus.SHIPPED, ShipmentStatus.EXCEPTION].includes(detail.value?.status))
const canTrack = computed(() =>
  (detail.value?.status === ShipmentStatus.PENDING || inTransit.value) && userStore.hasPerm('scm:shipment:track')
)
async function loadDetail(id) {
  detailLoading.value = true
  try {
    detail.value = await getShipment(id)
  } finally {
    detailLoading.value = false
  }
}
function openDetail(record) {
  detail.value = undefined
  detailOpen.value = true
  loadDetail(record.id)
}
// 从应收应付单的来源单号等跳转过来（?id=发运单ID）时打开详情
useRouteOpen({ id: (id) => openDetail({ id }) })
const trackColor = (status) => ({ SIGNED: 'green', EXCEPTION: 'red', PENDING: 'gray' })[status] || 'blue'

const ACTIONS = {
  ship: { title: t('scm.shipment.ship'), contentLabel: t('common.field.remark'), placeholder: t('scm.shipment.shipPh') },
  track: { title: t('scm.shipment.addTrackTitle'), contentLabel: t('scm.shipment.tracks'), placeholder: t('scm.shipment.trackPh') },
  exception: { title: t('scm.shipment.markException'), contentLabel: t('scm.shipment.exceptionDesc'), placeholder: t('scm.shipment.exceptionPh') },
  sign: { title: t('scm.shipment.sign'), contentLabel: t('common.field.remark'), placeholder: t('scm.shipment.signPh') }
}
const action = reactive({ open: false, saving: false, type: 'ship', date: today(), trackingNo: '', content: '' })
function openAction(type) {
  Object.assign(action, { open: true, type, date: today(), trackingNo: detail.value.trackingNo || '', content: '' })
}
async function submitAction() {
  action.saving = true
  try {
    await shipmentAction(detail.value.id, action.type, {
      date: action.date,
      trackingNo: action.trackingNo || null,
      content: action.content || null
    })
    message.success(t('common.msg.operationSuccess'))
    action.open = false
    await loadDetail(detail.value.id)
    load()
  } finally {
    action.saving = false
  }
}
</script>

<style scoped>
.on-doc {
  margin-bottom: 16px;
}
.sub-text {
  color: var(--app-text-3);
  font-size: 12px;
}
.ellipsis {
  max-width: 200px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.full {
  width: 100%;
}
.doc-desc {
  margin-bottom: 16px;
}
.section-title {
  font-weight: 500;
  margin-bottom: 16px;
}
.timeline {
  padding-left: 4px;
}
</style>
