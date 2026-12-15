<template>
  <a-modal v-model:open="open" :title="$t('scm.docNote.statementTitle', { no: docNo })" :footer="null" width="min(640px, 100vw)" destroy-on-close>
    <div class="hint">{{ $t('scm.docNote.statementHint') }}</div>
    <a-list :data-source="notes" size="small">
      <template #renderItem="{ item }">
        <a-list-item>
          <div class="note">
            <div class="head">
              <span class="doc">{{ docLabel(item) }}</span>
              <DictTag v-if="item.issueType" type="scm_doc_issue_type" :value="item.issueType" />
              <DictTag v-if="item.status" type="scm_doc_issue_status" :value="item.status" />
              <span v-if="item.materialId" class="material">{{ materialLabel(item) }}</span>
            </div>
            <div class="content">{{ item.content }}</div>
            <div class="sub-text">
              {{ item.createByName || '-' }} · {{ item.createTime }}
              <template v-if="item.assigneeName"> · {{ $t('scm.docNote.assigneeOf', { name: item.assigneeName }) }}</template>
            </div>
          </div>
          <template v-if="item.status" #actions>
            <a-tooltip :title="$t('scm.docNote.handle')">
              <a @click="detailRef.open(item.id)"><SolutionOutlined /></a>
            </a-tooltip>
          </template>
        </a-list-item>
      </template>
    </a-list>
    <DocIssueDetail ref="detailRef" @changed="emit('changed')" />
  </a-modal>
</template>

<script setup>
import { ref } from 'vue'
import { SolutionOutlined } from '@ant-design/icons-vue'
import DictTag from '@/components/DictTag.vue'
import DocIssueDetail from './DocIssueDetail.vue'
import { docLabel, materialLabel } from './docNote'

/** 往来对账单中某张出入库单相关的备注与事项（只显示，不影响对账金额）：open(单据号, 备注列表) */
const emit = defineEmits(['changed'])
const open = ref(false)
const docNo = ref('')
const notes = ref([])
const detailRef = ref()

function show(no, list) {
  docNo.value = no
  notes.value = list || []
  open.value = true
}

defineExpose({ open: show })
</script>

<style scoped>
.hint {
  color: var(--ant-color-text-tertiary, #999);
  font-size: 12px;
}
.note {
  flex: 1;
  min-width: 0;
}
.head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px;
}
.doc,
.material {
  font-weight: 500;
}
.content {
  margin: 4px 0;
  white-space: pre-wrap;
  word-break: break-all;
}
</style>
