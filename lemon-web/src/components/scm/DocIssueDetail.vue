<template>
  <a-drawer v-model:open="open" :title="$t('scm.docNote.detailTitle')" width="min(640px, 100vw)" destroy-on-close>
    <template #extra>
      <a-space v-if="detail && detail.status && canHandle">
        <template v-if="active">
          <a-button size="small" @click="actionRef.open(detail, 'assign')">{{ $t('scm.docNote.action.assign') }}</a-button>
          <a-button size="small" @click="actionRef.open(detail, 'process')">{{ $t('scm.docNote.action.process') }}</a-button>
          <a-button size="small" @click="actionRef.open(detail, 'cancel')">{{ $t('scm.docNote.action.cancel') }}</a-button>
          <a-button size="small" type="primary" @click="actionRef.open(detail, 'finish')">{{ $t('scm.docNote.action.finish') }}</a-button>
        </template>
        <a-button v-else size="small" @click="actionRef.open(detail, 'reopen')">{{ $t('scm.docNote.action.reopen') }}</a-button>
      </a-space>
    </template>
    <a-spin :spinning="loading">
      <template v-if="detail">
        <a-descriptions :column="{ xs: 1, sm: 2 }" size="small" bordered class="block">
          <a-descriptions-item :label="$t('scm.docNote.issueType')">
            <DictTag v-if="detail.issueType" type="scm_doc_issue_type" :value="detail.issueType" />
            <span v-else>{{ $t('scm.docNote.note') }}</span>
          </a-descriptions-item>
          <a-descriptions-item :label="$t('common.field.status')">
            <DictTag v-if="detail.status" type="scm_doc_issue_status" :value="detail.status" />
            <span v-else>-</span>
          </a-descriptions-item>
          <a-descriptions-item :label="$t('scm.docNote.doc')">{{ docLabel(detail) }}</a-descriptions-item>
          <a-descriptions-item :label="$t('scm.docNote.partner')">{{ detail.partnerName || '-' }}</a-descriptions-item>
          <a-descriptions-item :label="$t('scm.docNote.line')" :span="2">{{ materialLabel(detail) || $t('scm.docNote.linePlaceholder') }}</a-descriptions-item>
          <a-descriptions-item :label="$t('scm.docNote.content')" :span="2"><div class="pre">{{ detail.content }}</div></a-descriptions-item>
          <a-descriptions-item :label="$t('scm.docNote.creator')">{{ detail.createByName || '-' }} {{ detail.createTime }}</a-descriptions-item>
          <a-descriptions-item :label="$t('scm.docNote.assignee')">{{ detail.assigneeName || $t('scm.docNote.unassigned') }}</a-descriptions-item>
          <a-descriptions-item v-if="detail.finishTime" :label="$t('scm.docNote.finishTime')" :span="2">{{ detail.finishTime }}</a-descriptions-item>
        </a-descriptions>

        <template v-if="detail.status">
          <div class="title">{{ $t('scm.docNote.logs') }}</div>
          <a-timeline v-if="logs.length">
            <a-timeline-item v-for="l in logs" :key="l.id" :color="ACTION_COLORS[l.action] || 'gray'">
              <div>
                <DictTag type="scm_doc_issue_action" :value="l.action" />
                <span class="sub-text">{{ l.createTime }} · {{ l.userName || '-' }}</span>
                <span v-if="l.assigneeName" class="sub-text"> · {{ $t('scm.docNote.assigneeOf', { name: l.assigneeName }) }}</span>
              </div>
              <div v-if="l.content" class="pre">{{ l.content }}</div>
            </a-timeline-item>
          </a-timeline>
          <a-empty v-else :description="$t('scm.docNote.noLogs')" />
        </template>
      </template>
    </a-spin>
    <DocIssueActionModal ref="actionRef" @success="onChanged" />
  </a-drawer>
</template>

<script setup>
import { computed, ref } from 'vue'
import DictTag from '@/components/DictTag.vue'
import DocIssueActionModal from './DocIssueActionModal.vue'
import { getDocNote, listDocNoteLogs } from '@/api/scm/docNote'
import { useUserStore } from '@/store/user'
import { DocIssueAction, DocIssueStatus } from '@/constants/enums'
import { docLabel, materialLabel } from './docNote'

/** 待处理事项详情：基本信息、处理记录和处理操作（scm:docIssue:handle），open(id)，处理后触发 changed */
const emit = defineEmits(['changed'])
const userStore = useUserStore()
const canHandle = computed(() => userStore.hasPerm('scm:docIssue:handle'))

const ACTION_COLORS = {
  [DocIssueAction.CREATE]: 'gray',
  [DocIssueAction.ASSIGN]: 'blue',
  [DocIssueAction.PROCESS]: 'blue',
  [DocIssueAction.FINISH]: 'green',
  [DocIssueAction.CANCEL]: 'gray',
  [DocIssueAction.REOPEN]: 'orange'
}

const open = ref(false)
const loading = ref(false)
const detail = ref(null)
const logs = ref([])
const actionRef = ref()
const active = computed(() => [DocIssueStatus.OPEN, DocIssueStatus.PROCESSING].includes(detail.value?.status))

async function load(id) {
  loading.value = true
  try {
    detail.value = await getDocNote(id)
    logs.value = detail.value.status ? await listDocNoteLogs(id) : []
  } finally {
    loading.value = false
  }
}

function show(id) {
  detail.value = null
  logs.value = []
  open.value = true
  load(id)
}

async function onChanged() {
  await load(detail.value.id)
  emit('changed')
}

defineExpose({ open: show })
</script>

<style scoped>
.block {
  margin-bottom: 16px;
}
.title {
  font-weight: 600;
  margin: 8px 0 12px;
}
.pre {
  white-space: pre-wrap;
  word-break: break-all;
}
</style>
