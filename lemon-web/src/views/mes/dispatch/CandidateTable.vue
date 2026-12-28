<template>
  <div class="toolbar">
    <a-space wrap>
      <WorkCenterSelect v-model:value="workCenterId" :placeholder="$t('mes.wo.workCenter')" allow-clear class="filter" @update:value="load" />
      <a-input-search :value="keyword" :placeholder="$t('mes.dispatch.keywordPh')" allow-clear class="filter" @update:value="(v) => emit('update:keyword', v)" @search="load" />
      <span class="sub-text">{{ $t('mes.dispatch.candidateTip') }}</span>
    </a-space>
    <a-button v-perm="'mes:dispatch:edit'" type="primary" :disabled="!selected.length" @click="emit('dispatch', rows.filter((r) => selected.includes(r.opId)))">
      <template #icon><TeamOutlined /></template>{{ selected.length ? $t('mes.dispatch.dispatchN', { n: selected.length }) : $t('mes.dispatch.dispatch') }}
    </a-button>
  </div>
  <a-table
    row-key="opId"
    size="small"
    :columns="columns"
    :data-source="rows"
    :loading="loading"
    :pagination="false"
    :row-selection="{ selectedRowKeys: selected, onChange: (keys) => (selected = keys) }"
    :scroll="{ x: 1180, y: '100%' }"
  >
    <template #bodyCell="{ column, record }">
      <template v-if="column.key === 'material'">{{ record.materialCode }} {{ record.materialName }}</template>
      <template v-else-if="column.key === 'op'">
        {{ record.opSeq }} {{ record.opName }}
        <a-tag v-if="record.outsource === 1" color="orange" :bordered="false">{{ $t('mes.opOutsource.outsourced') }}</a-tag>
      </template>
      <template v-else-if="column.key === 'plan'">{{ record.planStart || '-' }}<template v-if="record.planEnd"> ~ {{ record.planEnd }}</template></template>
      <template v-else-if="column.key === 'availableQty'"><b>{{ formatQty(record.availableQty) }}</b> {{ record.unit }}</template>
      <template v-else-if="column.qty">{{ formatQty(record[column.key]) }}</template>
    </template>
  </a-table>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import { TeamOutlined } from '@ant-design/icons-vue'
import { useI18n } from 'vue-i18n'
import WorkCenterSelect from '@/components/mes/WorkCenterSelect.vue'
import { formatQty } from '@/components/wms/wms'
import { dispatchCandidates } from '@/api/mes/dispatch'

/** 待派工的工序：勾选后触发 dispatch(工序列表) */
const props = defineProps({ keyword: String })
const emit = defineEmits(['update:keyword', 'dispatch'])
const { t } = useI18n()
const rows = ref([])
const selected = ref([])
const loading = ref(false)
const workCenterId = ref()

const qty = (key, title, width = 100) => ({ title, key, qty: true, width, align: 'right' })
const columns = [
  { title: t('mes.dispatch.woNo'), dataIndex: 'woNo', width: 150 },
  { title: t('mes.wo.product'), key: 'material', width: 220, ellipsis: true },
  { title: t('mes.wo.op'), key: 'op', width: 150 },
  { title: t('mes.wo.workCenter'), dataIndex: 'workCenterName', width: 120 },
  { title: t('mes.wo.planDate'), key: 'plan', width: 200 },
  qty('woQty', t('mes.dispatch.woQty')),
  qty('doneQty', t('mes.dispatch.doneQty')),
  qty('dispatchedQty', t('mes.dispatch.dispatchedQty'), 110),
  { title: t('mes.dispatch.availableQty'), key: 'availableQty', width: 120, align: 'right', fixed: 'right' }
]

async function load() {
  loading.value = true
  try {
    rows.value = await dispatchCandidates({ keyword: props.keyword || undefined, workCenterId: workCenterId.value })
    selected.value = selected.value.filter((id) => rows.value.some((r) => r.opId === id))
  } finally {
    loading.value = false
  }
}
onMounted(load)
defineExpose({ reload: load })
</script>

<style scoped>
.toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  margin-bottom: 12px;
}
.filter {
  width: 200px;
}
.sub-text {
  color: var(--app-text-3);
  font-size: 12px;
}
</style>
