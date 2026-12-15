<template>
  <!-- 修改待生效人事异动的生效日期：改为今天或之前时立即生效 -->
  <a-modal v-model:open="visible" :title="$t('hr.employee.rescheduleTitle', { name })" :confirm-loading="saving" destroy-on-close @ok="submit">
    <a-form ref="formRef" :model="form" layout="vertical">
      <a-form-item :label="$t('hr.employee.effectiveDate')" name="changeDate" :rules="[{ required: true, message: $t('hr.employee.effectiveDateRequired') }]"
        :extra="$t('hr.employee.rescheduleTip')">
        <a-date-picker v-model:value="form.changeDate" value-format="YYYY-MM-DD" class="full" />
      </a-form-item>
    </a-form>
  </a-modal>
</template>

<script setup>
import { reactive, ref } from 'vue'
import { message } from 'ant-design-vue'
import { rescheduleChange } from '@/api/hr'
import { t } from '@/locales'

const emit = defineEmits(['success'])

const visible = ref(false)
const saving = ref(false)
const name = ref('')
const formRef = ref()
const form = reactive({ id: undefined, changeDate: undefined })

/** @param change 待生效的异动 { id, type, changeDate } */
function open(employeeName, change) {
  name.value = employeeName
  Object.assign(form, { id: change.id, changeDate: change.changeDate })
  visible.value = true
}

async function submit() {
  await formRef.value.validate()
  saving.value = true
  try {
    await rescheduleChange(form.id, form.changeDate)
    message.success(t('hr.employee.rescheduled'))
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
</style>
