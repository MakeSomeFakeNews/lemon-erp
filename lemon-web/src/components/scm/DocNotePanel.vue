<template>
  <div class="doc-note-panel">
    <div v-if="canAdd" class="toolbar">
      <a-button size="small" type="primary" :disabled="!bizId" @click="noteRef.open({ bizType, bizId, lines })">
        <template #icon><PlusOutlined /></template>{{ $t('scm.docNote.add') }}
      </a-button>
      <span class="hint">{{ $t('scm.docNote.hint') }}</span>
    </div>
    <a-list :data-source="list" :loading="loading" size="small" :locale="{ emptyText: $t('scm.docNote.empty') }">
      <template #renderItem="{ item }">
        <a-list-item>
          <div class="note">
            <div class="head">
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
          <template #actions>
            <a-tooltip v-if="item.status" :title="$t('scm.docNote.handle')">
              <a @click="detailRef.open(item.id)"><SolutionOutlined /></a>
            </a-tooltip>
            <a-tooltip v-if="item.editable" :title="$t('common.action.edit')">
              <a @click="noteRef.open({ bizType, bizId, lines, note: item })"><EditOutlined /></a>
            </a-tooltip>
            <a-popconfirm v-if="item.editable" :title="$t('scm.docNote.confirmDelete')" @confirm="remove(item.id)">
              <a class="danger"><DeleteOutlined /></a>
            </a-popconfirm>
          </template>
        </a-list-item>
      </template>
    </a-list>
    <DocNoteModal ref="noteRef" @success="load" />
    <DocIssueDetail ref="detailRef" @changed="load" />
  </div>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { DeleteOutlined, EditOutlined, PlusOutlined, SolutionOutlined } from '@ant-design/icons-vue'
import DictTag from '@/components/DictTag.vue'
import DocIssueDetail from './DocIssueDetail.vue'
import DocNoteModal from './DocNoteModal.vue'
import { deleteDocNote, listDocNote } from '@/api/scm/docNote'
import { useAction } from '@/composables/useAction'
import { useUserStore } from '@/store/user'
import { materialLabel } from './docNote'

/**
 * 单据备注（类似附件面板）：任何状态的单据都可以追加，可关联明细商品、登记为待处理事项；不改变单据本身。
 * bizType 为 scm_sales、scm_salesOut、scm_customer 等，lines 为单据明细（id、materialCode、materialName、spec）。
 * 查看与单据相同，追加需要 scm:docNote:add，本人登记、未开始处理的可以修改删除，事项处理需要 scm:docIssue:handle
 */
const props = defineProps({
  bizType: { type: String, required: true },
  bizId: [Number, String],
  lines: { type: Array, default: () => [] }
})
const emit = defineEmits(['count'])

const userStore = useUserStore()
const canAdd = computed(() => userStore.hasPerm('scm:docNote:add'))
const list = ref([])
const loading = ref(false)
const noteRef = ref()
const detailRef = ref()

async function load() {
  if (!props.bizId) {
    list.value = []
    emit('count', 0)
    return
  }
  loading.value = true
  try {
    list.value = await listDocNote(props.bizType, props.bizId)
    emit('count', list.value.length)
  } finally {
    loading.value = false
  }
}
watch(() => [props.bizType, props.bizId], load, { immediate: true })

const remove = useAction(deleteDocNote, { successKey: 'common.msg.deleted', reload: () => load() })

defineExpose({ reload: load })
</script>

<style scoped>
.toolbar {
  margin-bottom: 8px;
}
.hint {
  margin-left: 8px;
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
.material {
  font-weight: 500;
}
.content {
  margin: 4px 0;
  white-space: pre-wrap;
  word-break: break-all;
}
.danger {
  color: #ff4d4f;
}
</style>
