<template>
  <FormDrawer page :drawer="drawer" :create-title="$t('wms.doc.createTitle', { kind: conf.label })" :edit-title="$t('wms.doc.editTitle', { kind: conf.label })" width="min(1280px, 100vw)">
    <a-form ref="formRef" :model="form" :rules="rules" layout="vertical">
      <a-row :gutter="16">
        <a-col v-if="conf.typeDict" :xs="24" :sm="12" :lg="6">
          <a-form-item :label="conf.typeLabel" name="bizType">
            <a-select
              :value="form.bizType"
              :placeholder="$t('common.placeholder.selectName', { name: conf.typeLabel })"
              :options="typeOptions"
              option-label-prop="label"
              :dropdown-match-select-width="false"
              @change="onBizTypeChange"
            >
              <template #option="{ label, hint }">
                <div class="type-option" :title="hint">
                  <span>{{ label }}</span>
                  <span v-if="hint" class="type-hint">{{ hint }}</span>
                </div>
              </template>
            </a-select>
          </a-form-item>
        </a-col>
        <a-col v-if="categoryDict" :xs="24" :sm="12" :lg="6">
          <a-form-item :label="categoryLabel" name="ioCategory" :extra="$t('wms.doc.ioCategoryTip')">
            <a-select
              v-model:value="form.ioCategory"
              allow-clear
              :placeholder="$t('wms.common.optional')"
              :options="toOptions(dict[categoryDict])"
            />
          </a-form-item>
        </a-col>
        <a-col :xs="24" :sm="12" :lg="6">
          <a-form-item :label="conf.warehouseLabel" name="warehouseId">
            <WarehouseSelect
              :value="form.warehouseId"
              :allow-clear="false"
              :types="consignIn ? ['CONSIGN_IN'] : undefined"
              :exclude-types="kind === 'in' && !consignIn ? ['CONSIGN_IN'] : undefined"
              :placeholder="consignIn ? $t('wms.doc.selectConsignWarehouse') : $t('wms.common.selectWarehouse')"
              @update:value="onWarehouseChange"
            />
          </a-form-item>
        </a-col>
        <a-col v-if="kind === 'transfer'" :xs="24" :sm="12" :lg="6">
          <a-form-item :label="$t('wms.doc.toWarehouse')" name="toWarehouseId">
            <WarehouseSelect :value="form.toWarehouseId" :allow-clear="false" @update:value="onToWarehouseChange" />
          </a-form-item>
        </a-col>
        <a-col :xs="24" :sm="12" :lg="6">
          <a-form-item :label="$t('wms.common.bizDate')" name="bizDate">
            <a-date-picker v-model:value="form.bizDate" value-format="YYYY-MM-DD" class="full" />
          </a-form-item>
        </a-col>
        <a-col v-if="kind === 'transfer'" :xs="24" :sm="12" :lg="6">
          <a-form-item :label="$t('wms.doc.inTransitTransfer')" name="inTransit" :extra="$t('wms.doc.inTransitTip')">
            <a-switch v-model:checked="form.inTransit" :checked-children="$t('wms.doc.inTransit')" :un-checked-children="$t('wms.doc.directTransfer')" />
          </a-form-item>
        </a-col>
        <a-col v-if="kind === 'transfer' && form.inTransit" :xs="24" :sm="12" :lg="6">
          <a-form-item :label="$t('wms.transit.expectedDate')" name="expectedDate" :extra="$t('wms.transit.expectedDateTip')">
            <a-date-picker v-model:value="form.expectedDate" value-format="YYYY-MM-DD" class="full" :placeholder="$t('wms.common.optional')" />
          </a-form-item>
        </a-col>
        <a-col v-if="form.originId" :span="24">
          <a-alert type="info" show-icon class="origin-tip" :message="$t('wms.transit.supplementOf', { no: form.originNo || form.originId })" />
        </a-col>
        <a-col :span="24">
          <a-form-item :label="$t('common.field.remark')" name="remark">
            <a-input v-model:value="form.remark" :maxlength="255" :placeholder="$t('wms.common.optional')" />
          </a-form-item>
        </a-col>
      </a-row>
      <TransferTerms v-if="kind === 'transfer'" ref="termsRef" :form="form" />

      <div class="items-head">
        <span class="section-title">{{ $t('wms.doc.itemsTitle', { n: form.items.length, total: formatQty(totalQty) }) }}</span>
        <a-space>
          <a-button v-if="kind !== 'out'" :disabled="!(kind === 'in' ? form.warehouseId : form.toWarehouseId)" @click="putaway">
            {{ $t('wms.doc.suggestLocation') }}
          </a-button>
          <a-button v-if="kind === 'in'" type="primary" ghost @click="addRow">
            <template #icon><PlusOutlined /></template>{{ $t('wms.doc.addMaterial') }}
          </a-button>
          <a-button v-else type="primary" ghost :disabled="!form.warehouseId" @click="pickerOpen = true">
            <template #icon><PlusOutlined /></template>{{ $t('wms.doc.pickFromStock') }}
          </a-button>
        </a-space>
      </div>

      <DocLineTools v-if="kind !== 'transfer'" :key="layoutKey" ref="lineTools" :storage-key="layoutKey" :columns="columns"
        :items="form.items" :append="kind === 'in' ? appendImport : undefined" show-weight />
      <a-table
        row-key="key"
        size="small"
        class="items-table"
        :columns="lineTools?.columns || columns"
        :data-source="form.items"
        :pagination="false"
        :scroll="{ x: scrollX }"
        :locale="{ emptyText: kind === 'in' ? $t('wms.doc.emptyIn') : $t('wms.doc.emptyOut') }"
      >
        <template #bodyCell="{ column, record, index }">
          <template v-if="column.key === 'material'">
            <a-form-item v-if="kind === 'in'" :name="['items', index, 'materialId']" :rules="requiredRule($t('wms.common.selectMaterial'))" class="cell-item">
              <MaterialSelect v-model:value="record.materialId" :label="record.materialLabel" @select="(m) => applyMaterial(record, m)" />
            </a-form-item>
            <template v-else>
              <div>{{ record.materialCode }} {{ record.materialName }}</div>
              <div class="sub-text">{{ record.spec }}</div>
            </template>
            <div class="row-tags">
              <a-tag v-if="record.batchEnabled === 1" color="blue" :bordered="false">{{ $t('wms.common.batch') }}</a-tag>
              <a-tag v-if="record.serialEnabled === 1" color="purple" :bordered="false">{{ $t('wms.common.serialNo') }}</a-tag>
            </div>
          </template>
          <template v-else-if="column.key === 'location'">
            <LocationSelect v-if="kind === 'in'" v-model:value="record.locationId" :warehouse-id="form.warehouseId" />
            <span v-else>{{ locationText(record.locationCode) }}</span>
          </template>
          <template v-else-if="column.key === 'toLocation'">
            <LocationSelect v-model:value="record.toLocationId" :warehouse-id="form.toWarehouseId" />
          </template>
          <template v-else-if="column.key === 'batchNo'">
            <a-form-item
              v-if="kind === 'in'"
              :name="['items', index, 'batchNo']"
              :rules="record.batchEnabled === 1 ? requiredRule($t('wms.common.inputBatchNo')) : []"
              class="cell-item"
            >
              <a-input v-model:value="record.batchNo" :maxlength="64" :disabled="record.batchEnabled !== 1" :placeholder="$t('wms.common.batchNo')" />
            </a-form-item>
            <span v-else>{{ record.batchNo || '-' }}</span>
          </template>
          <template v-else-if="column.key === 'productionDate'">
            <a-date-picker v-model:value="record.productionDate" value-format="YYYY-MM-DD" :disabled="record.batchEnabled !== 1" class="full" />
          </template>
          <template v-else-if="column.key === 'expiryDate'">
            <a-date-picker v-model:value="record.expiryDate" value-format="YYYY-MM-DD" :disabled="record.batchEnabled !== 1" class="full" />
          </template>
          <template v-else-if="column.key === 'qty'">
            <a-form-item :name="['items', index, 'qty']" :rules="requiredRule($t('wms.common.inputQty'))" class="cell-item">
              <a-input-number
                v-model:value="record.qty"
                :min="0"
                :precision="record.serialEnabled === 1 ? 0 : 4"
                :addon-after="record.unit || undefined"
                class="full"
              />
            </a-form-item>
            <div v-if="record.available != null" class="sub-text">{{ $t('wms.common.availableN', { n: formatQty(record.available) }) }}</div>
          </template>
          <template v-else-if="column.key === 'costPrice'">
            <a-input-number v-model:value="record.costPrice" :min="0" :max="999999999999" :precision="4" class="full" :placeholder="$t('wms.doc.costPricePh')" />
          </template>
          <TransferPriceCell
            v-else-if="TRANSFER_PRICE_KEYS.includes(column.key)"
            :column-key="column.key"
            :row="record"
            :differential="differential"
          />
          <template v-else-if="column.key === 'serialNos'">
            <SerialInput
              v-if="record.serialEnabled === 1"
              v-model:value="record.serialNos"
              :expected="record.qty ?? 0"
              :source="kind === 'in' ? undefined : serialSource(record)"
              :placeholder="kind === 'in' ? $t('wms.doc.serialInputTip') : $t('wms.doc.serialPickTip')"
            />
            <span v-else class="sub-text">-</span>
          </template>
          <template v-else-if="column.key === 'remark'">
            <a-input v-model:value="record.remark" :maxlength="255" />
          </template>
          <template v-else-if="column.key === 'action'">
            <a-button type="link" danger size="small" @click="form.items.splice(index, 1)">
              <template #icon><DeleteOutlined /></template>
            </a-button>
          </template>
        </template>
      </a-table>
    </a-form>

    <StockPicker v-model:open="pickerOpen" :warehouse-id="form.warehouseId" @pick="onPick" />
  </FormDrawer>
</template>

<script setup>
import DocLineTools from '@/components/common/DocLineTools.vue'
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { Modal, message } from 'ant-design-vue'
import { DeleteOutlined, PlusOutlined } from '@ant-design/icons-vue'
import FormDrawer from '@/components/FormDrawer.vue'
import LocationSelect from './LocationSelect.vue'
import MaterialSelect from './MaterialSelect.vue'
import SerialInput from './SerialInput.vue'
import StockPicker from './StockPicker.vue'
import TransferPriceCell from './TransferPriceCell.vue'
import TransferTerms from './TransferTerms.vue'
import WarehouseSelect from './WarehouseSelect.vue'
import { addDoc, getDoc, updateDoc } from '@/api/wms/doc'
import { unitCosts } from '@/api/wms/stock'
import { useDict } from '@/composables/useDict'
import { useFormDrawer } from '@/composables/useFormDrawer'
import { useUserStore } from '@/store/user'
import { toOptions } from '@/utils/dict'
import { DOC_KINDS, availableQty, docTypeOptions, fillPutaway, formatQty, ioCategoryDict, locationText, rowKey, today } from './wms'
import { setInboundMaterial, TRANSFER_PRICE_KEYS, docFormColumns, pickItem, toRow, transferForm, transferPayload } from './wms'

import { StockInType, TransferPricing } from '@/constants/enums'
/**
 * 新增 / 编辑出入库单（草稿）。入库手工录入物料；出库、调拨从仓库现有库存中选择。
 * 通过 ref 调用 openCreate() / openEdit(record)，保存成功后触发 success
 */
const props = defineProps({
  kind: { type: String, required: true }
})
const emit = defineEmits(['success'])
const { t } = useI18n()
const userStore = useUserStore()

const conf = computed(() => DOC_KINDS[props.kind])
const dict = useDict('wms_in_type', 'wms_out_type', 'wms_in_category', 'wms_out_category')
/**
 * 类型下拉列出字典中的全部类型：手工单据只能选其他出入库、寄售入库、报废出库，
 * 采购、销售、生产、项目等类型不可选，提示由哪种业务单据自动生成
 */
const typeOptions = computed(() => docTypeOptions(props.kind, dict[conf.value.typeDict]))
/** 寄售入库：供应商的货寄售入库到供应商寄售仓（不计存货成本），只能选供应商寄售仓；其他入库不能选供应商寄售仓 */
const consignIn = computed(() => props.kind === 'in' && form.value.bizType === StockInType.CONSIGN_IN)
/** 收发类别：其他入库选入库类别，其他出库、报废出库选出库类别（业务字典，成本凭证按类别取对方科目） */
const categoryDict = computed(() => ioCategoryDict(props.kind, form.value.bizType))
const categoryLabel = computed(() => (props.kind === 'in' ? t('wms.doc.inCategory') : t('wms.doc.outCategory')))

/** 成本价：其他入库填写入库成本（默认当前均价，可改为 0）；寄售入库不计存货成本，不填写 */
const showCost = computed(() => props.kind === 'in' && !consignIn.value)
/** 调拨的调出成本价、调拨价、调拨金额只给有「查看成本金额」权限的人 */
const canCost = computed(() => userStore.hasPerm('wms:stock:cost'))
const differential = computed(() => !!form.value.transferPricing && form.value.transferPricing !== TransferPricing.SAME)
const columns = computed(() => [
  ...docFormColumns(props.kind, { cost: showCost.value, transferPrice: props.kind === 'transfer' && canCost.value }),
  { title: '', key: 'action', width: 50, fixed: 'right' }
])
const layoutKey = computed(() => 'stock-lines-' + props.kind + (showCost.value ? '-cost' : ''))
const lineTools = ref()
function appendImport(m) {
  addRow()
  const item = form.value.items.at(-1)
  item.materialId = m.id
  applyMaterial(item, { ...m, label: [m.code, m.name, m.spec].filter(Boolean).join(' ') }, false)
  return item
}
const scrollX = computed(() => (lineTools.value?.columns || columns.value).reduce((sum, c) => sum + c.width, 0))

const requiredRule = (msg) => [{ required: true, message: msg }]
const rules = computed(() => ({
  bizType: requiredRule(t('common.rule.requiredSelect', { name: conf.value.typeLabel })),
  warehouseId: requiredRule(t('wms.common.selectWarehouse')),
  toWarehouseId: requiredRule(t('wms.doc.selectToWarehouse')),
  bizDate: requiredRule(t('wms.doc.selectBizDate'))
}))

const emptyForm = () => ({
  id: undefined,
  bizType: undefined,
  ioCategory: undefined,
  warehouseId: undefined,
  toWarehouseId: undefined,
  bizDate: today(),
  inTransit: false,
  expectedDate: undefined,
  originId: undefined,
  originNo: undefined,
  remark: '',
  ...transferForm(),
  items: []
})

const drawer = useFormDrawer({
  emptyForm,
  fetch: async (record) => {
    const doc = await getDoc(props.kind, record.id)
    const items = doc.items.map(toRow)
    await loadCurrentCosts(items)
    return {
      ...doc,
      ...(props.kind === 'transfer' ? transferForm(doc) : {}),
      ioCategory: doc.ioCategory || undefined,
      inTransit: doc.inTransit === true || doc.inTransit === 1,
      items
    }
  },
  create: async (data) => {
    await confirmZeroCost(data)
    return addDoc(props.kind, data)
  },
  update: async (id, data) => {
    await confirmZeroCost(data)
    return updateDoc(props.kind, id, data)
  },
  toPayload: (f) => ({
    bizType: f.bizType,
    ioCategory: ioCategoryDict(props.kind, f.bizType) ? f.ioCategory || null : null,
    warehouseId: f.warehouseId,
    toWarehouseId: f.toWarehouseId,
    bizDate: f.bizDate,
    ...(props.kind === 'transfer'
      ? { inTransit: !!f.inTransit, expectedDate: f.inTransit ? f.expectedDate || null : null, originId: f.originId || null, ...transferPayload(f) }
      : {}),
    remark: f.remark,
    items: f.items.map((i) => ({
      ...pickItem(i, props.kind === 'in' && f.bizType !== StockInType.CONSIGN_IN),
      ...(props.kind === 'transfer' && differential.value ? { transferPrice: i.transferPrice ?? null } : {})
    }))
  }),
  onSuccess: () => emit('success')
})
const { form, formRef } = drawer

/** 成本价为 0 的行（如赠品）需要明确确认，避免漏填按 0 入账 */
function confirmZeroCost(data) {
  const zero = data.items.filter((i) => i.costPrice != null && Number(i.costPrice) === 0).length
  if (!zero) return Promise.resolve()
  return new Promise((resolve, reject) =>
    Modal.confirm({
      title: t('wms.doc.zeroCostTitle'),
      content: t('wms.doc.zeroCostContent', { n: zero }),
      onOk: () => resolve(),
      onCancel: () => reject({ handled: true })
    })
  )
}

/** 调拨明细显示当前均价（调出成本价在确认时生成） */
async function loadCurrentCosts(rows) {
  if (props.kind !== 'transfer' || !canCost.value || !rows.length) return
  const m = await unitCosts([...new Set(rows.map((r) => r.materialId))])
  rows.forEach((r) => (r.currentCost = m[r.materialId] == null ? null : Number(m[r.materialId])))
}

const totalQty = computed(() => form.value.items.reduce((sum, i) => sum + (Number(i.qty) || 0), 0))

function addRow() {
  form.value.items.push({ key: rowKey(), materialId: undefined, locationId: null, qty: undefined })
}

/** 入库选择物料后，按物料的管理方式清理批次、序列号 */
function applyMaterial(row, material, fetchCost = true) {
  setInboundMaterial(row, material)
  applyDefaultLocation(row)
  // 成本价默认当前均价（可修改）；均价只给有「查看成本金额」权限的人，其他人不填时按确认时的均价
  if (showCost.value) row.costPrice = null
  if (fetchCost && showCost.value && userStore.hasPerm('wms:stock:cost')) {
    unitCosts([material.id]).then((m) => {
      if (row.materialId === material.id && row.costPrice == null && m[material.id] != null) row.costPrice = Number(m[material.id])
    })
  }
  // 扫的是辅助单位条码（如整箱）：数量为空时按一个辅助单位折算成基本单位
  if (material.scanRatio && row.qty == null && material.serialEnabled !== 1) row.qty = material.scanRatio
}

/** 物料的默认仓库就是单据仓库时，带出默认库位（不覆盖已选的库位） */
function applyDefaultLocation(row) {
  if (!row.locationId && row.defaultLocationId && row.defaultWarehouseId && row.defaultWarehouseId === form.value.warehouseId) {
    row.locationId = row.defaultLocationId
  }
}

/** 按上架策略为没有选库位的行推荐库位（调拨为调入库位） */
async function putaway() {
  const transfer = props.kind === 'transfer'
  const n = await fillPutaway(transfer ? form.value.toWarehouseId : form.value.warehouseId, form.value.items, transfer ? 'toLocationId' : 'locationId')
  message.info(n ? t('wms.doc.suggested', { n }) : t('wms.doc.noSuggestion'))
}

/** 切换寄售入库与其他入库时仓库类型不同，清空已选仓库；收发类别的字典不同时清空类别 */
function onBizTypeChange(type) {
  const prev = form.value.bizType
  form.value.bizType = type
  if (ioCategoryDict(props.kind, type) !== ioCategoryDict(props.kind, prev)) form.value.ioCategory = undefined
  if (props.kind === 'in' && form.value.warehouseId && (type === StockInType.CONSIGN_IN) !== (prev === StockInType.CONSIGN_IN)) onWarehouseChange(null)
}

/** 出库、调拨的明细来自所选仓库的库存，换仓库后清空明细；入库清空库位 */
function onWarehouseChange(id) {
  if (id === form.value.warehouseId) return
  form.value.warehouseId = id
  if (props.kind === 'in') {
    form.value.items.forEach((i) => {
      i.locationId = null
      applyDefaultLocation(i)
    })
  } else if (form.value.items.length) {
    form.value.items = []
    message.info(t('wms.doc.warehouseChanged'))
  }
}

function onToWarehouseChange(id) {
  form.value.toWarehouseId = id
  form.value.items.forEach((i) => (i.toLocationId = null))
}

const serialSource = (row) => ({
  warehouseId: form.value.warehouseId,
  locationId: row.locationId || undefined,
  materialId: row.materialId,
  batchNo: row.batchNo || undefined
})

// 从库存选择：同一库存位置已在明细中时跳过
const pickerOpen = ref(false)
const termsRef = ref()
function onPick(stocks) {
  const start = form.value.items.length
  const exists = new Set(form.value.items.map((i) => `${i.locationId || 0}|${i.materialId}|${i.batchNo || ''}`))
  let skipped = 0
  for (const s of stocks) {
    const key = `${s.locationId || 0}|${s.materialId}|${s.batchNo || ''}`
    if (exists.has(key)) {
      skipped++
      continue
    }
    form.value.items.push(
      toRow({
        materialId: s.materialId,
        materialCode: s.materialCode,
        materialName: s.materialName,
        spec: s.spec,
        unit: s.unit,
        batchEnabled: s.batchEnabled,
        serialEnabled: s.serialEnabled,
        locationId: s.locationId,
        locationCode: s.locationCode,
        batchNo: s.batchNo,
        available: availableQty(s),
        qty: undefined
      })
    )
  }
  if (skipped) message.info(t('wms.doc.skipped', { n: skipped }))
  // 新选择的调拨明细：取当前均价，差价调拨按表头的依据 × 系数带出调拨价
  const added = form.value.items.slice(start)
  if (props.kind === 'transfer' && added.length) {
    loadCurrentCosts(added)
    termsRef.value?.recalc(added)
  }
}

defineExpose({ openCreate: drawer.openCreate, openEdit: drawer.openEdit })
</script>

<style scoped>
.full {
  width: 100%;
}
.origin-tip {
  margin-bottom: 16px;
}
.items-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin: 8px 0 12px;
}
.section-title {
  font-weight: 500;
}
.type-option {
  display: flex;
  justify-content: space-between;
  gap: 16px;
}
.type-hint {
  color: var(--app-text-3);
  font-size: 12px;
}
.items-table :deep(.ant-table-cell) {
  vertical-align: top;
}
.cell-item {
  margin-bottom: 0;
}
.row-tags {
  margin-top: 4px;
}
.row-tags:empty {
  display: none;
}
.sub-text {
  color: var(--app-text-3);
  font-size: 12px;
}
</style>
