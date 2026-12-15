<template>
  <a-modal
    v-model:open="open"
    :title="action ? $t(`scm.docNote.action.${action}`) : ''"
    :confirm-loading="saving"
    width="min(480px, 100vw)"
    destroy-on-close
    @ok="submit"
  >
    <a-form ref="formRef" :model="form" :rules="rules" layout="vertical">
      <a-form-item v-if="action === 'assign'" :label="$t('scm.docNote.assignee')" name="assigneeId">
        <IdentityUserSelect v-model:value="form.assigneeId" :label="form.assigneeName" />
      </a-form-item>
      <a-form-item :label="$t('scm.docNote.actionContent')" name="content">
        <a-textarea
          v-model:value="form.content"
          :rows="3"
          :maxlength="1000"
          show-count
          :placeholder="action ? $t(`scm.docNote.actionContentPlaceholder.${action}`) : ''"
        />
      </a-form-item>
    </a-form>
  </a-modal>
</template>

<script setup>
import { computed, ref } from 'vue'
import { message } from 'ant-design-vue'
import { useI18n } from 'vue-i18n'
import IdentityUserSelect from '@/components/common/IdentityUserSelect.vue'
import { handleDocIssue } from '@/api/scm/docNote'

/**
 * 待处理事项的处理：open(事项, 动作)，动作为 assign 指派 / process 处理记录 / finish 完成 / cancel 取消 / reopen 重新打开。
 * 处理记录、取消、重新打开必须填写说明
 */
const emit = defineEmits(['success'])
const { t } = useI18n()
const REQUIRED = ['process', 'cancel', 'reopen']

const open = ref(false)
const saving = ref(false)
const formRef = ref()
const action = ref('')
const noteId = ref(null)
const form = ref({})

const rules = computed(() => ({
  assigneeId: action.value === 'assign' ? [{ required: true, message: t('scm.docNote.assigneeRequired') }] : [],
  content: REQUIRED.includes(action.value) ? [{ required: true, whitespace: true, message: t('scm.docNote.actionContentRequired') }] : []
}))

function show(note, act) {
  noteId.value = note.id
  action.value = act
  form.value = { content: '', assigneeId: act === 'assign' ? (note.assigneeId ?? undefined) : undefined, assigneeName: note.assigneeName }
  open.value = true
}

async function submit() {
  await formRef.value.validate()
  saving.value = true
  try {
    await handleDocIssue(noteId.value, action.value, {
      content: form.value.content?.trim() || null,
      assigneeId: action.value === 'assign' ? form.value.assigneeId : null
    })
    message.success(t('common.msg.operationSuccess'))
    open.value = false
    emit('success')
  } finally {
    saving.value = false
  }
}

defineExpose({ open: show })
</script>
