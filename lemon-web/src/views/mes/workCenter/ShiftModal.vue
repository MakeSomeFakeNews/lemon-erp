<template>
  <a-modal v-model:open="visible" :title="$t('mes.shift.title')" width="min(760px, 100vw)" :confirm-loading="saving" @ok="submit">
    <a-alert type="info" show-icon class="tip" :message="$t('mes.shift.tip')" />
    <a-table row-key="key" size="small" :columns="columns" :data-source="rows" :pagination="false" :locale="{ emptyText: $t('mes.shift.empty') }">
      <template #bodyCell="{ column, record, index }">
        <a-input v-if="column.key === 'name'" v-model:value="record.name" :maxlength="32" :placeholder="$t('mes.shift.namePh')" />
        <a-time-picker v-else-if="column.key === 'startTime'" v-model:value="record.startTime" format="HH:mm" value-format="HH:mm" :allow-clear="false" @change="fillHours(record)" />
        <template v-else-if="column.key === 'endTime'">
          <a-time-picker v-model:value="record.endTime" format="HH:mm" value-format="HH:mm" :allow-clear="false" @change="fillHours(record)" />
          <div v-if="overnight(record)" class="sub-text">{{ $t('mes.shift.overnight') }}</div>
        </template>
        <a-input-number v-else-if="column.key === 'hours'" v-model:value="record.hours" :min="0" :max="24" :precision="2" :addon-after="$t('mes.workCenter.hours')" class="full" />
        <a-button v-else-if="column.key === 'action'" type="link" danger size="small" @click="rows.splice(index, 1)"><DeleteOutlined /></a-button>
      </template>
    </a-table>
    <a-button type="dashed" block class="add" @click="add"><template #icon><PlusOutlined /></template>{{ $t('mes.shift.add') }}</a-button>
  </a-modal>
</template>

<script setup>
import { ref } from 'vue'
import { message } from 'ant-design-vue'
import { DeleteOutlined, PlusOutlined } from '@ant-design/icons-vue'
import { useI18n } from 'vue-i18n'
import { listShifts, saveShifts } from '@/api/mes/base'
import { rowKey } from '@/components/wms/wms'

/** 生产班次设置：open()，保存后触发 success */
const emit = defineEmits(['success'])
const { t } = useI18n()
const visible = ref(false)
const saving = ref(false)
const rows = ref([])
const columns = [
  { title: t('mes.shift.name'), key: 'name' },
  { title: t('mes.shift.start'), key: 'startTime', width: 130 },
  { title: t('mes.shift.end'), key: 'endTime', width: 130 },
  { title: t('mes.shift.hours'), key: 'hours', width: 150 },
  { title: '', key: 'action', width: 50 }
]
const minutes = (v) => Number(v.slice(0, 2)) * 60 + Number(v.slice(3, 5))
const overnight = (r) => !!r.startTime && !!r.endTime && minutes(r.endTime) <= minutes(r.startTime)
/** 起止时间变化时带出工时，超过 5 小时的扣 1 小时休息，可修改 */
function fillHours(r) {
  if (!r.startTime || !r.endTime) return
  const span = (minutes(r.endTime) - minutes(r.startTime) + (overnight(r) ? 1440 : 0)) / 60
  r.hours = Math.round((span > 5 ? span - 1 : span) * 100) / 100
}
const add = () => rows.value.push({ key: rowKey(), id: null, name: '', startTime: undefined, endTime: undefined, hours: undefined })

async function open() {
  rows.value = (await listShifts()).map((s) => ({ ...s, key: rowKey(), hours: Number(s.hours) }))
  visible.value = true
}
async function submit() {
  if (rows.value.some((r) => !r.name.trim() || !r.startTime || !r.endTime || !(r.hours > 0))) return message.warning(t('mes.shift.required'))
  saving.value = true
  try {
    await saveShifts(rows.value.map(({ id, name, startTime, endTime, hours }) => ({ id: id ?? null, name: name.trim(), startTime, endTime, hours })))
    message.success(t('common.msg.saveSuccess'))
    visible.value = false
    emit('success')
  } finally {
    saving.value = false
  }
}
defineExpose({ open })
</script>

<style scoped>
.tip {
  margin-bottom: 12px;
}
.full {
  width: 100%;
}
.add {
  margin-top: 8px;
}
.sub-text {
  color: var(--app-text-3);
  font-size: 12px;
}
</style>
