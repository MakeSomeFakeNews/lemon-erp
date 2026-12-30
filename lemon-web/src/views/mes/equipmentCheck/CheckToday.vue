<template>
  <div class="toolbar">
    <a-space wrap>
      <WorkCenterSelect v-model:value="workCenterId" :placeholder="$t('mes.wo.workCenter')" allow-clear class="filter" @update:value="load" />
      <a-input-search v-model:value="keyword" :placeholder="$t('mes.eqCheck.keywordPh')" allow-clear class="filter" @search="load" />
      <a-checkbox v-model:checked="uncheckedOnly">{{ $t('mes.eqCheck.uncheckedOnly') }}</a-checkbox>
    </a-space>
    <span class="sub-text">{{ $t('mes.eqCheck.summary', { done: doneCount, total: requiredCount, abnormal: abnormalCount }) }}</span>
  </div>
  <a-table row-key="equipmentId" size="middle" :columns="columns" :data-source="shown" :loading="loading" :pagination="false" :scroll="{ x: 960, y: '100%' }" :locale="{ emptyText: $t('mes.eqCheck.empty') }">
    <template #bodyCell="{ column, record }">
      <template v-if="column.key === 'equipment'">
        <div>{{ record.name }}</div>
        <div class="sub-text">{{ record.code }}<template v-if="record.location"> · {{ record.location }}</template></div>
      </template>
      <template v-else-if="column.key === 'status'"><DictTag type="mes_equipment_status" :value="record.status" /></template>
      <template v-else-if="column.key === 'result'">
        <a v-if="record.checkId" @click="canList && emit('open', record.checkId)"><DictTag type="mes_check_result" :value="record.result" /></a>
        <a-tag v-else-if="record.required" color="orange" :bordered="false">{{ $t('mes.eqCheck.unchecked') }}</a-tag>
        <span v-else class="sub-text">{{ $t('mes.eqCheck.notRequired') }}</span>
      </template>
      <template v-else-if="column.key === 'check'"><template v-if="record.checkId">{{ record.checkByName }} {{ (record.checkTime || '').slice(11, 16) }}</template></template>
      <template v-else-if="column.key === 'action'">
        <a-button v-perm="'mes:eqCheck:add'" :type="record.checkId ? 'default' : 'primary'" size="small" @click="formRef.open(record.equipmentId)">
          {{ record.checkId ? $t('mes.eqCheck.again') : $t('mes.eqCheck.check') }}
        </a-button>
      </template>
    </template>
  </a-table>
  <CheckForm ref="formRef" @success="load" />
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import DictTag from '@/components/DictTag.vue'
import WorkCenterSelect from '@/components/mes/WorkCenterSelect.vue'
import { todayChecks } from '@/api/mes/equipmentCheck'
import { useDict } from '@/composables/useDict'
import { CheckResult } from '@/constants/enums'
import { useUserStore } from '@/store/user'
import CheckForm from './CheckForm.vue'

/** 今天的点检情况：设置了点检项目的设备。触发 open(记录 ID) */
const emit = defineEmits(['open'])
const { t } = useI18n()
useDict('mes_equipment_status', 'mes_check_result')
const canList = useUserStore().hasPerm('mes:eqCheck:list')
const rows = ref([])
const loading = ref(false)
const keyword = ref('')
const workCenterId = ref()
const uncheckedOnly = ref(false)
const formRef = ref()
const shown = computed(() => (uncheckedOnly.value ? rows.value.filter((r) => r.required && !r.checkId) : rows.value))
const required = computed(() => rows.value.filter((r) => r.required))
const requiredCount = computed(() => required.value.length)
const doneCount = computed(() => required.value.filter((r) => r.checkId).length)
const abnormalCount = computed(() => rows.value.filter((r) => r.result === CheckResult.ABNORMAL).length)

const columns = [
  { title: t('mes.eqCheck.equipment'), key: 'equipment', width: 240 },
  { title: t('mes.wo.workCenter'), dataIndex: 'workCenterName', width: 140 },
  { title: t('mes.eqCheck.equipmentStatus'), key: 'status', width: 100 },
  { title: t('mes.eqCheck.itemCount'), dataIndex: 'itemCount', width: 90, align: 'right' },
  { title: t('mes.eqCheck.todayResult'), key: 'result', width: 120 },
  { title: t('mes.eqCheck.checker'), key: 'check', width: 150 },
  { title: '', key: 'action', width: 110, fixed: 'right' }
]

async function load() {
  loading.value = true
  try {
    rows.value = await todayChecks({ keyword: keyword.value || undefined, workCenterId: workCenterId.value })
  } finally {
    loading.value = false
  }
}
onMounted(load)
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
