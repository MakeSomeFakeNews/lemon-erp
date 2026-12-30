<template>
  <a-modal v-model:open="visible" :title="task ? $t('mes.wo.reportTitle', { op: `${task.opSeq} ${task.opName}` }) : ''" :confirm-loading="saving" @ok="submit">
    <template v-if="task">
      <div class="sub-text block">{{ task.woNo }} · {{ task.materialCode }} {{ task.materialName }} · {{ $t('mes.dispatch.reportHint', { left: formatQty(task.remainingQty), can: formatQty(task.reportableQty) }) }}</div>
      <a-alert v-if="task.firstArticlePending" type="warning" show-icon class="block" :message="$t('mes.wo.firstArticlePending')" />
      <a-form layout="vertical">
        <a-row :gutter="16">
          <a-col :span="12">
            <a-form-item :label="$t('mes.wo.goodQty')" required><a-input-number v-model:value="form.goodQty" :min="0" class="full" /></a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item :label="$t('mes.wo.scrapQty')"><a-input-number v-model:value="form.scrapQty" :min="0" class="full" /></a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item :label="$t('mes.wo.actualHours')" required><a-input-number v-model:value="form.hours" :min="0" :precision="2" :addon-after="$t('mes.wo.hoursUnit')" class="full" /></a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item :label="$t('mes.wo.reportDate')" required><a-date-picker v-model:value="form.reportDate" value-format="YYYY-MM-DD" class="full" /></a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item :label="$t('mes.wo.equipment')"><EquipmentSelect v-model:value="form.equipmentId" :label="task.equipmentName" :placeholder="$t('mes.wo.notSpecified')" /></a-form-item>
          </a-col>
          <a-col v-if="shifts.length" :span="12">
            <a-form-item :label="$t('mes.shift.shift')"><ShiftSelect v-model:value="form.shiftId" :shifts="shifts" :allow-clear="false" /></a-form-item>
          </a-col>
          <a-col v-if="task.molds?.length" :span="12">
            <a-form-item :label="$t('mes.wo.mold')">
              <a-select v-model:value="form.moldId" allow-clear :placeholder="$t('mes.wo.notUsed')" :options="task.molds.map((m) => ({ value: m.id, label: $t('mes.wo.moldOption', { code: m.code, name: m.name, n: m.cavities }) }))" />
            </a-form-item>
          </a-col>
        </a-row>
        <a-form-item :label="$t('common.field.remark')"><a-input v-model:value="form.remark" :maxlength="255" /></a-form-item>
      </a-form>
    </template>
  </a-modal>
</template>

<script setup>
import { reactive, ref } from 'vue'
import { message } from 'ant-design-vue'
import { useI18n } from 'vue-i18n'
import EquipmentSelect from '@/components/mes/EquipmentSelect.vue'
import ShiftSelect from '@/components/mes/ShiftSelect.vue'
import { formatQty } from '@/components/wms/wms'
import { currentShift } from '@/api/mes/base'
import { getMyTask, reportMyTask } from '@/api/mes/dispatch'

/** 从任务报工：open(任务 ID)，数量默认带出未完成的部分（不超过工序现在可报工的数量），操作员为本人 */
const emit = defineEmits(['success'])
const { t } = useI18n()
const visible = ref(false)
const saving = ref(false)
const task = ref()
const form = reactive({ reportDate: undefined, goodQty: undefined, scrapQty: 0, hours: undefined, equipmentId: undefined, moldId: undefined, shiftId: undefined, remark: '' })
const shifts = ref([])

async function open(id) {
  task.value = await getMyTask(id)
  const shift = await currentShift({ workCenterId: task.value.workCenterId, shiftId: task.value.shiftId ?? undefined })
  shifts.value = shift.shifts
  const qty = Math.min(Number(task.value.remainingQty), Number(task.value.reportableQty ?? 0))
  Object.assign(form, {
    reportDate: shift.date, shiftId: shift.shiftId ?? undefined, goodQty: qty, scrapQty: 0, hours: Math.round(Number(task.value.stdHours || 0) * qty * 100) / 100, remark: '',
    equipmentId: task.value.equipmentId ?? undefined, moldId: task.value.molds?.length === 1 ? task.value.molds[0].id : undefined
  })
  visible.value = true
}
async function submit() {
  if (form.goodQty == null || form.hours == null || !form.reportDate) return message.warning(t('mes.dispatch.reportRequired'))
  saving.value = true
  try {
    await reportMyTask(task.value.id, { ...form, scrapQty: form.scrapQty ?? 0, equipmentId: form.equipmentId ?? null, moldId: form.moldId ?? null, shiftId: form.shiftId ?? null })
    message.success(t('mes.wo.reportSuccess'))
    visible.value = false
    emit('success')
  } finally {
    saving.value = false
  }
}
defineExpose({ open })
</script>

<style scoped>
.full {
  width: 100%;
}
.block {
  margin-bottom: 12px;
}
.sub-text {
  color: var(--app-text-3);
  font-size: 12px;
}
</style>
