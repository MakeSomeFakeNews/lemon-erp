<template>
  <a-modal
    v-model:open="open"
    :title="editing ? $t('scm.docNote.edit') : forceIssue ? $t('scm.docNote.addIssue') : $t('scm.docNote.add')"
    :confirm-loading="saving"
    width="min(560px, 100vw)"
    destroy-on-close
    @ok="submit"
  >
    <a-form ref="formRef" :model="form" :rules="rules" layout="vertical">
      <a-form-item v-if="lineOptions.length" :label="$t('scm.docNote.line')" name="lineId">
        <a-select
          v-model:value="form.lineId"
          allow-clear
          show-search
          option-filter-prop="label"
          :placeholder="$t('scm.docNote.linePlaceholder')"
          :options="lineOptions"
        />
      </a-form-item>
      <a-form-item :label="$t('scm.docNote.content')" name="content">
        <a-textarea v-model:value="form.content" :rows="4" :maxlength="1000" show-count :placeholder="$t('scm.docNote.contentPlaceholder')" />
      </a-form-item>
      <a-form-item v-if="!forceIssue" name="asIssue" :extra="$t('scm.docNote.asIssueExtra')">
        <a-checkbox v-model:checked="form.asIssue">{{ $t('scm.docNote.asIssue') }}</a-checkbox>
      </a-form-item>
      <a-row v-if="form.asIssue" :gutter="16">
        <a-col :xs="24" :sm="12">
          <a-form-item :label="$t('scm.docNote.issueType')" name="issueType">
            <a-select v-model:value="form.issueType" :options="optionsWithCurrent(dict.scm_doc_issue_type, form.issueType)" />
          </a-form-item>
        </a-col>
        <a-col :xs="24" :sm="12">
          <a-form-item :label="$t('scm.docNote.assignee')" name="assigneeId">
            <IdentityUserSelect v-model:value="form.assigneeId" :label="form.assigneeName" />
          </a-form-item>
        </a-col>
      </a-row>
    </a-form>
  </a-modal>
</template>

<script setup>
import { computed, ref } from 'vue'
import { message } from 'ant-design-vue'
import { useI18n } from 'vue-i18n'
import IdentityUserSelect from '@/components/common/IdentityUserSelect.vue'
import { addDocNote, updateDocNote } from '@/api/scm/docNote'
import { useDict } from '@/composables/useDict'
import { optionsWithCurrent } from '@/utils/dict'

/**
 * 追加 / 修改单据备注：open({ bizType, bizId, lines, note, issue })。
 * lines 为单据明细（id、materialCode、materialName、spec），可关联到具体商品；issue 为 true 时直接登记事项（如客户本身的事项）
 */
const emit = defineEmits(['success'])
const { t } = useI18n()
const dict = useDict('scm_doc_issue_type')

const open = ref(false)
const saving = ref(false)
const formRef = ref()
const target = ref({ bizType: '', bizId: null })
const lines = ref([])
const editing = ref(null)
const forceIssue = ref(false)
const form = ref({})

const lineOptions = computed(() =>
  lines.value.map((l, i) => ({
    value: l.id,
    label: [i + 1, l.materialCode, l.materialName, l.spec, l.batchNo].filter(Boolean).join(' ')
  }))
)

const rules = computed(() => ({
  content: [{ required: true, whitespace: true, message: t('scm.docNote.contentRequired') }],
  issueType: form.value.asIssue ? [{ required: true, message: t('scm.docNote.issueTypeRequired') }] : []
}))

function show({ bizType, bizId, lines: docLines = [], lineId, note = null, issue = false }) {
  target.value = { bizType, bizId }
  lines.value = (docLines || []).filter((l) => l && l.id)
  editing.value = note
  forceIssue.value = issue
  form.value = note
    ? {
        lineId: note.lineId ?? undefined,
        content: note.content,
        asIssue: !!note.issueType,
        issueType: note.issueType ?? undefined,
        assigneeId: note.assigneeId ?? undefined,
        assigneeName: note.assigneeName
      }
    : { lineId, content: '', asIssue: issue, issueType: undefined, assigneeId: undefined }
  open.value = true
}

async function submit() {
  await formRef.value.validate()
  const f = form.value
  const payload = {
    lineId: f.lineId ?? null,
    content: f.content.trim(),
    issueType: f.asIssue ? f.issueType : null,
    assigneeId: f.asIssue ? (f.assigneeId ?? null) : null
  }
  saving.value = true
  try {
    if (editing.value) {
      await updateDocNote(editing.value.id, payload)
    } else {
      await addDocNote(target.value.bizType, target.value.bizId, payload)
    }
    message.success(t('common.msg.saveSuccess'))
    open.value = false
    emit('success')
  } finally {
    saving.value = false
  }
}

defineExpose({ open: show })
</script>
