<template>
  <!-- 人事异动：转正、调岗、调薪、离职；转正、调岗、离职的生效日期在今天之后时记为待生效 -->
  <a-modal
    v-model:open="visible"
    :title="$t('hr.employee.changeTitle', { type: changeLabel, name: target?.name || '' })"
    :confirm-loading="saving"
    destroy-on-close
    @ok="submit"
  >
    <a-form ref="formRef" :model="form" layout="vertical">
      <a-form-item :label="$t('hr.employee.effectiveDate')" name="changeDate" :rules="[{ required: true, message: $t('hr.employee.effectiveDateRequired') }]">
        <a-date-picker v-model:value="form.changeDate" value-format="YYYY-MM-DD" class="full" />
      </a-form-item>
      <template v-if="form.type === ChangeType.TRANSFER">
        <a-form-item :label="$t('hr.employee.toDept')" name="deptId" :rules="[{ required: true, message: $t('hr.employee.toDeptRequired') }]">
          <DeptSelect v-model:value="form.deptId" />
        </a-form-item>
        <a-form-item :label="$t('hr.employee.newPosition')" name="positionId">
          <PositionSelect v-model:value="form.positionId" />
        </a-form-item>
      </template>
      <a-form-item v-if="form.type === ChangeType.SALARY" :label="$t('hr.employee.newSalary')" name="salary" :rules="[{ required: true, message: $t('hr.employee.salaryRequired') }]">
        <a-input-number v-model:value="form.salary" :min="0" :precision="2" :addon-after="$t('hr.employee.perMonth')" class="full" />
      </a-form-item>
      <a-form-item :label="form.type === ChangeType.LEAVE ? $t('hr.employee.leaveReason') : $t('common.field.description')" name="reason">
        <a-textarea v-model:value="form.reason" :rows="2" :maxlength="255" />
      </a-form-item>
      <a-form-item v-if="form.type === ChangeType.LEAVE" :label="$t('hr.employee.handover')" name="handoverUserId" :extra="$t('hr.employee.handoverExtra')">
        <IdentityUserSelect v-model:value="form.handoverUserId" />
      </a-form-item>
      <a-alert v-if="scheduled" class="tip" type="info" show-icon :message="$t('hr.employee.scheduleTip', { date: form.changeDate })" />
      <a-alert v-if="form.type === ChangeType.LEAVE" class="tip" type="warning" show-icon :message="$t('hr.employee.leaveTip')" />
      <a-alert v-if="form.type === ChangeType.TRANSFER" class="tip" type="info" show-icon :message="$t('hr.employee.transferTip')" />
    </a-form>
  </a-modal>
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import { message } from 'ant-design-vue'
import dayjs from 'dayjs'
import DeptSelect from '@/components/fin/DeptSelect.vue'
import IdentityUserSelect from '@/components/common/IdentityUserSelect.vue'
import PositionSelect from '@/components/hr/PositionSelect.vue'
import { CHANGE_TYPES, SCHEDULABLE_CHANGES } from '@/components/hr/hr'
import { changeEmployee } from '@/api/hr'
import { ChangeType } from '@/constants/enums'
import { t } from '@/locales'

const emit = defineEmits(['success'])

const visible = ref(false)
const saving = ref(false)
const target = ref()
const formRef = ref()
const form = reactive({ type: undefined, changeDate: undefined, deptId: undefined, positionId: undefined, salary: undefined, reason: '', handoverUserId: undefined })
const changeLabel = computed(() => CHANGE_TYPES.find((c) => c.value === form.type)?.label || t('hr.employee.change'))
/** 生效日期在今天之后的转正、调岗、离职：提交后待生效 */
const scheduled = computed(() => SCHEDULABLE_CHANGES.includes(form.type) && !!form.changeDate && dayjs(form.changeDate).isAfter(dayjs(), 'day'))

function open(record, type) {
  target.value = record
  Object.assign(form, { type, changeDate: dayjs().format('YYYY-MM-DD'), deptId: record.deptId, positionId: record.positionId,
    salary: undefined, reason: '', handoverUserId: undefined })
  visible.value = true
}

async function submit() {
  await formRef.value.validate()
  saving.value = true
  try {
    const submitted = await changeEmployee(target.value.id, { ...form })
    message.success(submitted ? t('hr.employee.changeSubmitted', { type: changeLabel.value })
      : scheduled.value ? t('hr.employee.changeScheduled', { type: changeLabel.value, date: form.changeDate })
        : t('hr.employee.changeDone', { type: changeLabel.value }))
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
.tip + .tip {
  margin-top: 8px;
}
</style>
