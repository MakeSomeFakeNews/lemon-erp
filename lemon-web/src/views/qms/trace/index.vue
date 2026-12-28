<template>
  <div class="page">
    <a-card :bordered="false" class="page-card block">
      <div class="filters">
        <MaterialSelect v-model:value="query.materialId" :label="materialLabel" class="material" />
        <a-input v-model:value="query.batchNo" :placeholder="$t('mes.woDocForm.batchNo')" allow-clear class="batch" @press-enter="search" />
        <a-button type="primary" :loading="loading" @click="search">{{ $t('qms.trace.search') }}</a-button>
        <span class="sub-text">{{ $t('qms.trace.tip') }}</span>
      </div>
    </a-card>

    <template v-if="data">
      <a-card :bordered="false" class="page-card block">
        <a-alert v-if="data.truncated" type="warning" show-icon class="block" :message="$t('qms.trace.truncated')" />
        <a-descriptions :column="{ xs: 1, sm: 2, lg: 4 }" size="small">
          <a-descriptions-item :label="$t('mes.wo.material')">{{ data.batch.materialCode }} {{ data.batch.materialName }}</a-descriptions-item>
          <a-descriptions-item :label="$t('mes.woDocForm.batchNo')">{{ data.batch.batchNo }}</a-descriptions-item>
          <a-descriptions-item :label="$t('qms.trace.stockQty')">{{ formatQty(data.batch.stockQty) }} {{ data.batch.unit }}</a-descriptions-item>
          <a-descriptions-item :label="$t('qms.trace.impact')">{{ $t('qms.trace.impactText', { batches: productBatches, customers: customers }) }}</a-descriptions-item>
        </a-descriptions>
        <a-tabs v-model:active-key="tab" size="small">
          <a-tab-pane v-for="p in treeTabs" :key="p.key" :tab="`${p.tab} (${p.count})`">
            <a-table row-key="id" size="small" :columns="p.columns" :data-source="p.tree" :pagination="false" :scroll="{ x: 860 }" default-expand-all-rows>
              <template #bodyCell="{ column, record }">
                <template v-if="column.key === 'material'">{{ record.materialCode }} {{ record.materialName }}</template>
                <template v-else-if="column.key === 'batchNo'">
                  <a v-if="record.batchNo" @click="open(record)">{{ record.batchNo }}</a>
                  <span v-else class="sub-text">{{ p.key === 'forward' && !Number(record.qty) ? $t('qms.trace.unfinished') : $t('qms.trace.noBatch') }}</span>
                  <a-tag v-if="record.repeated" :bordered="false" class="tag">{{ $t('qms.trace.repeated') }}</a-tag>
                </template>
                <template v-else-if="column.key === 'qty'">{{ formatQty(record.qty) }} {{ record.unit }}</template>
                <template v-else-if="column.key === 'stockQty'">{{ record.batchNo ? formatQty(record.stockQty) : '-' }}</template>
              </template>
            </a-table>
          </a-tab-pane>
          <a-tab-pane v-for="p in tradeTabs" :key="p.key" :tab="`${p.tab} (${p.rows.length})`">
            <a-table :row-key="tradeKey" size="small" :columns="p.columns" :data-source="p.rows" :pagination="false" :scroll="{ x: 860 }">
              <template #bodyCell="{ column, record }">
                <template v-if="column.key === 'kind'"><DictTag type="scm_trade_kind" :value="record.kind" /></template>
                <template v-else-if="column.key === 'material'">{{ record.materialCode }} {{ record.materialName }}</template>
                <template v-else-if="column.key === 'qty'">{{ formatQty(record.qty) }} {{ record.unit }}</template>
              </template>
            </a-table>
          </a-tab-pane>
          <a-tab-pane key="quality" :tab="`${$t('qms.trace.quality')} (${data.inspections.length + data.ncrs.length})`">
            <a-table row-key="id" size="small" class="block" :columns="inspectionColumns" :data-source="data.inspections" :pagination="false">
              <template #bodyCell="{ column, record }">
                <template v-if="column.key === 'type'"><DictTag type="mes_qc_type" :value="record.type" /></template>
                <template v-else-if="column.key === 'qty'">{{ formatQty(record.inspectQty) }}</template>
                <template v-else-if="column.key === 'result'">
                  <a-tag v-if="record.status !== InspectionStatus.CONFIRMED" color="orange" :bordered="false">{{ $t('qms.trace.unconfirmed') }}</a-tag>
                  <DictTag v-else type="mes_qc_result" :value="record.result" />
                </template>
              </template>
            </a-table>
            <a-table row-key="id" size="small" :columns="ncrColumns" :data-source="data.ncrs" :pagination="false">
              <template #bodyCell="{ column, record }">
                <template v-if="column.key === 'qty'">{{ formatQty(record.qty) }}</template>
                <template v-else-if="column.key === 'status'"><DictTag type="qms_ncr_status" :value="record.status" /></template>
              </template>
            </a-table>
          </a-tab-pane>
        </a-tabs>
      </a-card>
    </template>
    <a-card v-else :bordered="false" class="page-card"><a-empty :description="$t('qms.trace.empty')" /></a-card>
  </div>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { message } from 'ant-design-vue'
import { useI18n } from 'vue-i18n'
import DictTag from '@/components/DictTag.vue'
import MaterialSelect from '@/components/wms/MaterialSelect.vue'
import { formatQty } from '@/components/wms/wms'
import { traceBatch } from '@/api/qms'
import { useDict } from '@/composables/useDict'
import { InspectionStatus } from '@/constants/enums'

/** 批次追溯：反向查用料批次和供应商，正向查产品批次和客户。可带 ?materialId=&batchNo= 打开（库存「批次与序列号」链接） */
useDict('scm_trade_kind', 'mes_qc_type', 'mes_qc_result', 'qms_ncr_status')
const { t } = useI18n()
const route = useRoute()
const router = useRouter()

const query = reactive({ materialId: undefined, batchNo: '' })
const materialLabel = ref()
const loading = ref(false)
const data = ref()
const tab = ref('backward')

function search() {
  if (!query.materialId || !query.batchNo?.trim()) return message.warning(t('qms.trace.required'))
  const next = { materialId: String(query.materialId), batchNo: query.batchNo.trim() }
  // 条件没变时地址不变，直接重新查询
  if (route.query.materialId === next.materialId && route.query.batchNo === next.batchNo) load()
  else router.replace({ query: next })
}
const open = (r) => router.push({ query: { materialId: String(r.materialId), batchNo: r.batchNo } })

let seq = 0
async function load() {
  const n = ++seq
  loading.value = true
  try {
    const d = await traceBatch({ materialId: query.materialId, batchNo: query.batchNo })
    if (n !== seq) return
    data.value = d
    materialLabel.value = `${d.batch.materialCode} ${d.batch.materialName}`
    // 默认显示有内容的一侧：原料看去向，成品看用料
    tab.value = !d.backward.length && d.forward.length ? 'forward' : 'backward'
  } catch {
    if (n === seq) data.value = undefined
  } finally {
    if (n === seq) loading.value = false
  }
}
const path = route.path
watch(
  () => [route.query.materialId, route.query.batchNo],
  ([materialId, batchNo]) => {
    // 页面保持在多标签页中，切到其他页面时地址变化不处理
    if (route.path !== path || !materialId || !batchNo) return
    query.materialId = Number(materialId)
    query.batchNo = batchNo
    load()
  },
  { immediate: true }
)

function toTree(rows) {
  const nodes = new Map(rows.map((r) => [r.id, { ...r }]))
  const roots = []
  for (const n of nodes.values()) {
    const parent = nodes.get(n.parentId)
    if (parent) (parent.children ||= []).push(n)
    else roots.push(n)
  }
  return roots
}
const treeColumns = (qtyTitle) => [
  { title: t('mes.wo.material'), key: 'material', width: 300 },
  { title: t('mes.woDocForm.batchNo'), key: 'batchNo', width: 200 },
  { title: t('mes.inspection.wo'), dataIndex: 'woNo', width: 150 },
  { title: qtyTitle, key: 'qty', width: 120, align: 'right' },
  { title: t('qms.trace.stockQty'), key: 'stockQty', width: 100, align: 'right' }
]
const treeTabs = computed(() => [
  { key: 'backward', tab: t('qms.trace.backward'), count: data.value.backward.length, tree: toTree(data.value.backward), columns: treeColumns(t('qms.trace.usedQty')) },
  { key: 'forward', tab: t('qms.trace.forward'), count: data.value.forward.length, tree: toTree(data.value.forward), columns: treeColumns(t('qms.trace.outputQty')) }
])
const tradeColumns = (partner) => [
  { title: partner, dataIndex: 'partnerName', width: 180 },
  { title: t('mes.wo.docNo'), dataIndex: 'docNo', width: 150 },
  { title: t('qms.trace.kind'), key: 'kind', width: 100 },
  { title: t('mes.wo.bizDate'), dataIndex: 'bizDate', width: 110 },
  { title: t('mes.wo.material'), key: 'material', width: 220 },
  { title: t('mes.woDocForm.batchNo'), dataIndex: 'batchNo', width: 140 },
  { title: t('common.field.quantity'), key: 'qty', width: 110, align: 'right' }
]
const tradeTabs = computed(() => [
  { key: 'purchases', tab: t('qms.trace.purchases'), rows: data.value.purchases, columns: tradeColumns(t('mes.mrp.supplier')) },
  { key: 'sales', tab: t('qms.trace.sales'), rows: data.value.sales, columns: tradeColumns(t('qms.trace.customer')) }
])
const tradeKey = (r) => `${r.docId}-${r.materialId}-${r.batchNo}`
const inspectionColumns = [
  { title: t('qms.trace.inspNo'), dataIndex: 'inspNo' },
  { title: t('mes.inspection.type'), key: 'type' },
  { title: t('mes.inspection.source'), dataIndex: 'sourceNo' },
  { title: t('mes.inspection.inspectQty'), key: 'qty', align: 'right' },
  { title: t('mes.inspection.conclusion'), key: 'result' },
  { title: t('mes.inspection.inspectDate'), dataIndex: 'inspectDate' }
]
const ncrColumns = [
  { title: t('qms.ncr.no'), dataIndex: 'ncrNo', width: 160 },
  { title: t('common.field.quantity'), key: 'qty', width: 100, align: 'right' },
  { title: t('qms.ncr.description'), dataIndex: 'description', ellipsis: true },
  { title: t('common.field.status'), key: 'status', width: 100 }
]

const productBatches = computed(() => new Set(data.value.forward.filter((n) => n.batchNo).map((n) => `${n.materialId}|${n.batchNo}`)).size)
const customers = computed(() => new Set(data.value.sales.map((s) => s.partnerId)).size)
</script>

<style scoped>
.filters {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
}
.material {
  width: 320px;
}
.batch {
  width: 200px;
}
.block {
  margin-bottom: 16px;
}
.sub-text {
  color: var(--app-text-3);
  font-size: 12px;
}
.tag {
  margin-left: 8px;
}
</style>
