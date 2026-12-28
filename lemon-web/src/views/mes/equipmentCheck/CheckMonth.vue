<template>
  <div class="toolbar">
    <a-date-picker v-model:value="month" picker="month" value-format="YYYY-MM" :allow-clear="false" @change="load" />
    <WorkCenterSelect v-model:value="workCenterId" :placeholder="$t('mes.wo.workCenter')" allow-clear class="filter" @update:value="load" />
    <span class="sub-text legend"><b class="ok">√</b> {{ $t('mes.eqCheck.normal') }} <b class="bad">×</b> {{ $t('mes.eqCheck.abnormal') }} <b class="miss">○</b> {{ $t('mes.eqCheck.missed') }}</span>
  </div>
  <a-table row-key="equipmentId" size="small" bordered :columns="columns" :data-source="rows" :loading="loading" :pagination="false" :scroll="{ x: 260 + days * 34 + 80, y: '100%' }">
    <template #bodyCell="{ column, record }">
      <template v-if="column.key === 'equipment'">{{ record.code }} {{ record.name }}</template>
      <template v-else-if="column.day"><b :class="cell(record, column.day).cls">{{ cell(record, column.day).text }}</b></template>
      <template v-else-if="column.key === 'missed'"><span :class="{ bad: missed(record) }">{{ missed(record) || '' }}</span></template>
    </template>
  </a-table>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import dayjs from 'dayjs'
import { useI18n } from 'vue-i18n'
import WorkCenterSelect from '@/components/mes/WorkCenterSelect.vue'
import { monthChecks } from '@/api/mes/equipmentCheck'
import { CheckResult } from '@/constants/enums'

/** 月度点检表：设备 × 日期；开工日没有点检的标记漏检（按工作日历，不区分设备当天是否闲置或维修） */
const { t } = useI18n()
const month = ref(dayjs().format('YYYY-MM'))
const workCenterId = ref()
const rows = ref([])
const loading = ref(false)
const days = computed(() => dayjs(`${month.value}-01`).daysInMonth())
const columns = computed(() => [
  { title: t('mes.eqCheck.equipment'), key: 'equipment', width: 200, fixed: 'left', ellipsis: true },
  ...Array.from({ length: days.value }, (_, i) => ({ title: String(i + 1), key: `d${i + 1}`, day: i + 1, width: 34, align: 'center' })),
  { title: t('mes.eqCheck.missedDays'), key: 'missed', width: 80, align: 'center', fixed: 'right' }
])
/** 今天还没有结束，不算漏检 */
const past = (d) => `${month.value}-${String(d).padStart(2, '0')}` < dayjs().format('YYYY-MM-DD')
const isMissed = (r, d) => !r.days[d] && r.workDays.includes(d) && past(d)
const missed = (r) => r.workDays.filter((d) => isMissed(r, d)).length
function cell(r, d) {
  if (r.days[d] === CheckResult.NORMAL) return { text: '√', cls: 'ok' }
  if (r.days[d] === CheckResult.ABNORMAL) return { text: '×', cls: 'bad' }
  return isMissed(r, d) ? { text: '○', cls: 'miss' } : { text: '', cls: '' }
}
async function load() {
  loading.value = true
  try {
    rows.value = await monthChecks({ month: month.value, workCenterId: workCenterId.value })
  } finally {
    loading.value = false
  }
}
onMounted(load)
</script>

<style scoped>
.toolbar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  margin-bottom: 12px;
}
.filter {
  width: 200px;
}
.legend b {
  margin-left: 8px;
}
.ok {
  color: var(--ant-color-success, #52c41a);
}
.bad {
  color: var(--status-critical);
}
.miss {
  color: var(--ant-color-warning, #faad14);
}
.sub-text {
  color: var(--app-text-3);
  font-size: 12px;
}
</style>
