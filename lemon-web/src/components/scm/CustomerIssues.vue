<template>
  <div class="customer-issues">
    <div class="toolbar">
      <a-space wrap>
        <a-button v-if="canAdd" size="small" type="primary" :disabled="!customerId" @click="noteRef.open({ bizType: CUSTOMER_NOTE, bizId: customerId, issue: true })">
          <template #icon><PlusOutlined /></template>{{ $t('scm.docNote.addIssue') }}
        </a-button>
        <a-checkbox v-model:checked="activeOnly" @change="reload">{{ $t('scm.docNote.activeOnly') }}</a-checkbox>
      </a-space>
      <div class="hint">{{ $t('scm.docNote.customerHint') }}</div>
    </div>
    <a-table
      row-key="id"
      size="small"
      :columns="columns"
      :data-source="list"
      :loading="loading"
      :pagination="pagination"
      :scroll="{ x: 760 }"
      @change="onTableChange"
    >
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'issueType'">
          <DictTag type="scm_doc_issue_type" :value="record.issueType" />
          <div><DictTag type="scm_doc_issue_status" :value="record.status" /></div>
        </template>
        <template v-else-if="column.key === 'content'">
          <a class="content" @click="detailRef.open(record.id)">{{ record.content }}</a>
          <div v-if="record.materialId" class="sub-text">{{ materialLabel(record) }}</div>
        </template>
        <template v-else-if="column.key === 'doc'">{{ docLabel(record) }}</template>
        <template v-else-if="column.key === 'assignee'">{{ record.assigneeName || $t('scm.docNote.unassigned') }}</template>
        <template v-else-if="column.key === 'created'">
          <div>{{ record.createByName || '-' }}</div>
          <div class="sub-text">{{ record.createTime }}</div>
        </template>
      </template>
    </a-table>
    <DocNoteModal ref="noteRef" @success="reload" />
    <DocIssueDetail ref="detailRef" @changed="load" />
  </div>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { PlusOutlined } from '@ant-design/icons-vue'
import DictTag from '@/components/DictTag.vue'
import DocIssueDetail from './DocIssueDetail.vue'
import DocNoteModal from './DocNoteModal.vue'
import { pageDocIssue } from '@/api/scm/docNote'
import { useUserStore } from '@/store/user'
import { CUSTOMER_NOTE, docLabel, materialLabel } from './docNote'

/**
 * 客户资料中的「待处理事项」：该客户全部单据（及客户本身）上登记的事项，默认只看未完成，可切换查看已完成的历史；
 * 可直接在客户上登记事项（如暂缓发货）。customerId 为往来单位中的客户 ID（scm_customer）
 */
const props = defineProps({
  customerId: [Number, String]
})
const { t } = useI18n()
const userStore = useUserStore()
const canAdd = computed(() => userStore.hasPerm('scm:docNote:add'))

const columns = [
  { title: t('scm.docNote.issueType'), key: 'issueType', width: 110 },
  { title: t('scm.docNote.content'), key: 'content', width: 260 },
  { title: t('scm.docNote.doc'), key: 'doc', width: 180 },
  { title: t('scm.docNote.assignee'), key: 'assignee', width: 100 },
  { title: t('scm.docNote.creator'), key: 'created', width: 150 }
]

const list = ref([])
const loading = ref(false)
const activeOnly = ref(true)
const page = reactive({ current: 1, pageSize: 10, total: 0 })
const pagination = computed(() => ({ current: page.current, pageSize: page.pageSize, total: page.total, size: 'small', showSizeChanger: false }))

async function load() {
  if (!props.customerId) {
    list.value = []
    return
  }
  loading.value = true
  try {
    const res = await pageDocIssue({
      customerId: props.customerId,
      active: activeOnly.value ? true : undefined,
      current: page.current,
      size: page.pageSize
    })
    list.value = res.records
    page.total = res.total
  } finally {
    loading.value = false
  }
}

function reload() {
  page.current = 1
  load()
}

function onTableChange(p) {
  page.current = p.current
  load()
}

watch(() => props.customerId, reload, { immediate: true })
defineExpose({ reload })
</script>

<style scoped>
.toolbar {
  margin-bottom: 8px;
}
.hint {
  margin-top: 4px;
  color: var(--ant-color-text-tertiary, #999);
  font-size: 12px;
}
.content {
  white-space: pre-wrap;
  word-break: break-all;
}
</style>
