<template>
  <div class="attachment-panel">
    <a-upload
      v-if="editable"
      :file-list="[]"
      :multiple="true"
      :custom-request="upload"
      :before-upload="check"
      :disabled="!bizId"
    >
      <a-button size="small" :loading="uploading > 0">
        <template #icon><UploadOutlined /></template>{{ $t('components.attachment.upload') }}
      </a-button>
      <span class="hint">{{ $t('components.attachment.maxSize', { n: configStore.attachmentMaxMb }) }}</span>
    </a-upload>
    <a-list :data-source="list" :loading="loading" size="small" :locale="{ emptyText: $t('components.attachment.empty') }">
      <template #renderItem="{ item }">
        <a-list-item>
          <a-list-item-meta>
            <template #title>
              <a @click="previewable(item) ? preview(item) : download(item)"><PaperClipOutlined /> {{ item.fileName }}</a>
            </template>
            <template #description>
              <div v-if="item.remark" class="remark">{{ item.remark }}</div>
              {{ formatSize(item.fileSize) }} · {{ item.createByName || '-' }} · {{ item.createTime }}
            </template>
          </a-list-item-meta>
          <template #actions>
            <a-tooltip v-if="previewable(item)" :title="$t('components.attachment.preview')">
              <a @click="preview(item)"><EyeOutlined /></a>
            </a-tooltip>
            <a-tooltip :title="$t('common.action.download')">
              <a @click="download(item)"><DownloadOutlined /></a>
            </a-tooltip>
            <a-tooltip v-if="editable" :title="$t('components.attachment.editRemark')">
              <a @click="openRemark(item)"><EditOutlined /></a>
            </a-tooltip>
            <a-popconfirm v-if="editable" :title="$t('components.attachment.confirmDelete')" @confirm="remove(item)">
              <a class="danger"><DeleteOutlined /></a>
            </a-popconfirm>
          </template>
        </a-list-item>
      </template>
    </a-list>

    <a-modal
      v-model:open="remarkOpen"
      :title="$t('components.attachment.editRemark')"
      :confirm-loading="remarkSaving"
      width="min(480px, 100vw)"
      @ok="saveRemark"
    >
      <div class="sub-text remark-file">{{ remarkItem?.fileName }}</div>
      <a-textarea v-model:value="remarkText" :rows="3" :maxlength="255" show-count :placeholder="$t('components.attachment.remarkPlaceholder')" />
    </a-modal>

    <a-modal
      :open="!!previewUrl"
      :title="previewItem?.fileName"
      :footer="null"
      width="min(960px, 100vw)"
      destroy-on-close
      @cancel="closePreview"
    >
      <div class="preview-body">
        <img v-if="previewKind === 'image'" :src="previewUrl" :alt="previewItem?.fileName" class="preview-image" />
        <iframe v-else-if="previewKind === 'pdf'" :src="previewUrl" :title="previewItem?.fileName" class="preview-pdf" />
      </div>
    </a-modal>
  </div>
</template>

<script setup>
import { onBeforeUnmount, ref, watch } from 'vue'
import { message } from 'ant-design-vue'
import { useI18n } from 'vue-i18n'
import { DeleteOutlined, DownloadOutlined, EditOutlined, EyeOutlined, PaperClipOutlined, UploadOutlined } from '@ant-design/icons-vue'
import { deleteAttachment, downloadAttachment, listAttachment, updateAttachmentRemark, uploadAttachment } from '@/api/system/attachment'
import { useConfigStore } from '@/store/config'
import { saveBlob } from '@/utils/excel'

/**
 * 单据附件：bizType 为后端 RecordType.code（如 scm_purchase），editable 控制上传、删除、修改备注。
 * 图片、PDF 可在页面中预览，其他格式（Word、Excel 等）下载后查看
 */
const props = defineProps({
  bizType: { type: String, required: true },
  bizId: [Number, String],
  editable: Boolean
})

const { t } = useI18n()
const configStore = useConfigStore()
const list = ref([])
const loading = ref(false)
const uploading = ref(0)

async function load() {
  if (!props.bizId) {
    list.value = []
    return
  }
  loading.value = true
  try {
    list.value = await listAttachment(props.bizType, props.bizId)
  } finally {
    loading.value = false
  }
}
watch(() => [props.bizType, props.bizId], load, { immediate: true })

function check(file) {
  if (file.size > configStore.attachmentMaxMb * 1024 * 1024) {
    message.warning(t('components.attachment.tooLarge', { name: file.name, n: configStore.attachmentMaxMb }))
    return false
  }
  return true
}

async function upload({ file, onSuccess, onError }) {
  uploading.value++
  try {
    const a = await uploadAttachment(props.bizType, props.bizId, file)
    list.value.push(a)
    onSuccess(a)
  } catch (e) {
    onError(e)
  } finally {
    uploading.value--
  }
}

async function download(item) {
  saveBlob(await downloadAttachment(item.id), item.fileName)
}

async function remove(item) {
  await deleteAttachment(item.id)
  list.value = list.value.filter((a) => a.id !== item.id)
  message.success(t('common.msg.deleted'))
}

// ---------------------------------------------------------------- 备注

const remarkOpen = ref(false)
const remarkSaving = ref(false)
const remarkItem = ref(null)
const remarkText = ref('')

function openRemark(item) {
  remarkItem.value = item
  remarkText.value = item.remark || ''
  remarkOpen.value = true
}

async function saveRemark() {
  remarkSaving.value = true
  try {
    const remark = remarkText.value.trim()
    await updateAttachmentRemark(remarkItem.value.id, remark)
    remarkItem.value.remark = remark || null
    remarkOpen.value = false
    message.success(t('common.msg.saveSuccess'))
  } finally {
    remarkSaving.value = false
  }
}

// ---------------------------------------------------------------- 预览（图片、PDF；按扩展名判断，用固定的安全类型生成本地地址）

const PREVIEW_TYPES = {
  png: ['image', 'image/png'],
  jpg: ['image', 'image/jpeg'],
  jpeg: ['image', 'image/jpeg'],
  gif: ['image', 'image/gif'],
  webp: ['image', 'image/webp'],
  bmp: ['image', 'image/bmp'],
  pdf: ['pdf', 'application/pdf']
}
const previewUrl = ref('')
const previewItem = ref(null)
const previewKind = ref('')

const extOf = (name) => (name || '').split('.').pop().toLowerCase()
const previewable = (item) => !!PREVIEW_TYPES[extOf(item.fileName)]

async function preview(item) {
  const [kind, type] = PREVIEW_TYPES[extOf(item.fileName)]
  const blob = await downloadAttachment(item.id)
  closePreview()
  previewItem.value = item
  previewKind.value = kind
  previewUrl.value = URL.createObjectURL(new Blob([blob], { type }))
}

function closePreview() {
  if (previewUrl.value) URL.revokeObjectURL(previewUrl.value)
  previewUrl.value = ''
  previewItem.value = null
}
onBeforeUnmount(closePreview)

function formatSize(n) {
  if (n == null) return '-'
  if (n < 1024) return `${n} B`
  if (n < 1024 * 1024) return `${(n / 1024).toFixed(1)} KB`
  return `${(n / 1024 / 1024).toFixed(1)} MB`
}
</script>

<style scoped>
.hint {
  margin-left: 8px;
  color: var(--ant-color-text-tertiary, #999);
  font-size: 12px;
}
.danger {
  color: #ff4d4f;
}
.remark {
  color: var(--ant-color-text-secondary, #666);
  white-space: pre-wrap;
  word-break: break-all;
}
.remark-file {
  margin-bottom: 8px;
}
.preview-body {
  display: flex;
  justify-content: center;
  max-height: 75vh;
  overflow: auto;
}
.preview-image {
  max-width: 100%;
  object-fit: contain;
}
.preview-pdf {
  width: 100%;
  height: 75vh;
  border: 0;
}
</style>
