<template>
  <div class="attachment-panel" @paste="onPaste">
    <div v-if="canUpload" class="upload-row">
      <a-upload :file-list="[]" :multiple="true" :accept="accept" :custom-request="upload" :before-upload="check">
        <a-button size="small" :loading="uploading > 0">
          <template #icon><UploadOutlined /></template>{{ $t('components.attachment.upload') }}
        </a-button>
      </a-upload>
      <!-- 粘贴截图（Ctrl / ⌘ + V）或拖入文件：点击后获得焦点，不打开文件选择框 -->
      <div
        class="paste-zone"
        :class="{ dragging }"
        tabindex="0"
        role="button"
        :aria-label="$t('components.attachment.pasteHint', { key: pasteKey })"
        @dragover.prevent="dragging = true"
        @dragleave="dragging = false"
        @drop.prevent="onDrop"
      >
        <ScissorOutlined /> {{ $t('components.attachment.pasteHint', { key: pasteKey }) }}
      </div>
      <span class="hint">{{ $t('components.attachment.maxSize', { n: configStore.attachmentMaxMb }) }}</span>
    </div>
    <a-list :data-source="items" :loading="loading" size="small" :locale="{ emptyText: $t('components.attachment.empty') }">
      <template #renderItem="{ item }">
        <a-list-item>
          <a-list-item-meta>
            <template v-if="thumbnails && isImage(item)" #avatar>
              <img v-if="thumbOf(item)" :src="thumbOf(item)" :alt="item.fileName" class="thumb" @click="preview(item)" />
              <div v-else class="thumb thumb-empty"><FileImageOutlined /></div>
            </template>
            <template #title>
              <a @click="previewable(item) ? preview(item) : download(item)"><PaperClipOutlined /> {{ item.fileName }}</a>
              <a-tag v-if="item.pending" color="orange" :bordered="false" class="pending-tag">{{ $t('components.attachment.pending') }}</a-tag>
            </template>
            <template #description>
              <div v-if="item.remark" class="remark">{{ item.remark }}</div>
              <template v-if="item.pending">{{ formatSize(item.fileSize) }}</template>
              <template v-else>{{ formatSize(item.fileSize) }} · {{ item.createByName || '-' }} · {{ item.createTime }}</template>
            </template>
          </a-list-item-meta>
          <template #actions>
            <a-tooltip v-if="previewable(item)" :title="$t('components.attachment.preview')">
              <a @click="preview(item)"><EyeOutlined /></a>
            </a-tooltip>
            <a-tooltip v-if="!item.pending" :title="$t('common.action.download')">
              <a @click="download(item)"><DownloadOutlined /></a>
            </a-tooltip>
            <a-tooltip v-if="editable && !item.pending && !item.locked" :title="$t('components.attachment.editRemark')">
              <a @click="openRemark(item)"><EditOutlined /></a>
            </a-tooltip>
            <a v-if="item.pending" class="danger" @click="removePending(item)"><DeleteOutlined /></a>
            <a-popconfirm v-else-if="editable && !item.locked" :title="$t('components.attachment.confirmDelete')" @confirm="remove(item)">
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
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { message } from 'ant-design-vue'
import { useI18n } from 'vue-i18n'
import {
  DeleteOutlined,
  DownloadOutlined,
  EditOutlined,
  EyeOutlined,
  FileImageOutlined,
  PaperClipOutlined,
  ScissorOutlined,
  UploadOutlined
} from '@ant-design/icons-vue'
import { deleteAttachment, downloadAttachment, listAttachment, updateAttachmentRemark, uploadAttachment } from '@/api/system/attachment'
import { useConfigStore } from '@/store/config'
import { saveBlob } from '@/utils/excel'

/**
 * 单据附件：bizType 为后端 RecordType.code（如 scm_purchase），editable 控制上传、删除、修改备注。
 * - 上传：选择文件（手机上可拍照）、拖入文件，或点击粘贴区后 Ctrl / ⌘ + V 粘贴截图，可多个
 * - 图片、PDF 可在页面中预览，其他格式（Word、Excel 等）下载后查看；thumbnails 时图片显示缩略图
 * - 单据提交、审核后后端锁定附件（RecordType.lockAttachmentsWhen）：他人上传的（item.locked）不显示删除、修改备注
 * - deferred：新建单据还没有 ID 时，选择的文件先暂存在页面中（显示「待上传」），保存单据后调用 flush(id) 上传；
 *   initialFiles 为打开时预先加入的文件（如智能录入识别用的票据图片）
 */
const props = defineProps({
  bizType: { type: String, required: true },
  bizId: [Number, String],
  editable: Boolean,
  deferred: Boolean,
  thumbnails: Boolean,
  initialFiles: { type: Array, default: () => [] },
  /** 选择文件时的类型过滤（如 image/*,.pdf），为空不限 */
  accept: String,
  /** 加载失败时不提示、显示为空（如流程详情中展示的单据附件，单据可能已删除） */
  silent: Boolean
})

const { t } = useI18n()
const configStore = useConfigStore()
const list = ref([])
const pending = ref([])
const loading = ref(false)
const uploading = ref(0)
const dragging = ref(false)
const pasteKey = /Mac|iPhone|iPad/.test(navigator.platform) ? '⌘' : 'Ctrl'

const canUpload = computed(() => props.editable && (!!props.bizId || props.deferred))
const items = computed(() => [...list.value, ...pending.value])

async function load() {
  if (!props.bizId) {
    list.value = []
    return
  }
  loading.value = true
  try {
    list.value = await listAttachment(props.bizType, props.bizId, props.silent)
  } catch (e) {
    if (!props.silent) throw e
    list.value = []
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

let pendingSeq = 0
/** 加入文件：已有单据 ID 时直接上传，否则（deferred）暂存待保存后上传 */
async function addFiles(files) {
  for (const file of files) {
    if (!check(file)) continue
    if (props.bizId) {
      await upload({ file, onSuccess: () => {}, onError: () => {} })
    } else if (props.deferred) {
      pending.value.push({ id: `p${++pendingSeq}`, pending: true, file, fileName: file.name, fileSize: file.size, url: localUrl(file) })
    }
  }
}
watch(() => props.initialFiles, (files) => files?.length && addFiles(files), { immediate: true })

async function upload({ file, onSuccess, onError }) {
  if (!props.bizId) {
    // 新建单据（deferred）：a-upload 选择的文件先暂存
    await addFiles([file])
    onSuccess()
    return
  }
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

/** 剪贴板中的截图、文件（文字照常粘贴到输入框）；截图没有有意义的文件名，按时间命名 */
function onPaste(e) {
  if (!canUpload.value) return
  const files = [...(e.clipboardData?.items || [])].filter((i) => i.kind === 'file').map((i) => i.getAsFile()).filter(Boolean)
  if (!files.length) return
  e.preventDefault()
  const stamp = new Date().toTimeString().slice(0, 8).replace(/:/g, '')
  addFiles(
    files.map((f, i) => {
      const ext = (f.type.split('/')[1] || 'png').replace('jpeg', 'jpg')
      return f.name && f.name !== 'image.png' ? f : new File([f], `screenshot-${stamp}${i ? '-' + i : ''}.${ext}`, { type: f.type })
    })
  )
}

function onDrop(e) {
  dragging.value = false
  addFiles([...(e.dataTransfer?.files || [])])
}

function removePending(item) {
  pending.value = pending.value.filter((p) => p.id !== item.id)
  if (item.url) URL.revokeObjectURL(item.url)
}

/**
 * 新建单据保存后上传暂存的文件，返回上传失败的个数（失败的留在列表中，错误已由请求拦截器提示）
 * @param {number|string} id 新单据的 ID
 */
async function flush(id) {
  let failed = 0
  for (const item of [...pending.value]) {
    try {
      await uploadAttachment(props.bizType, id, item.file)
      removePending(item)
    } catch {
      failed++
    }
  }
  if (failed) message.warning(t('components.attachment.flushFailed', { n: failed }))
  return failed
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
const isImage = (item) => PREVIEW_TYPES[extOf(item.fileName)]?.[0] === 'image'
/** 本地文件按扩展名对应的安全类型生成地址，不能预览的格式不生成 */
const localUrl = (file) => {
  const type = PREVIEW_TYPES[extOf(file.name)]?.[1]
  return type ? URL.createObjectURL(new Blob([file], { type })) : null
}

async function preview(item) {
  const [kind, type] = PREVIEW_TYPES[extOf(item.fileName)]
  const url = item.pending ? item.url : URL.createObjectURL(new Blob([await downloadAttachment(item.id)], { type }))
  closePreview()
  previewItem.value = item
  previewKind.value = kind
  previewUrl.value = url
}

function closePreview() {
  // 待上传文件的地址随文件保留（列表缩略图、再次预览），移除时释放
  if (previewUrl.value && !previewItem.value?.pending) URL.revokeObjectURL(previewUrl.value)
  previewUrl.value = ''
  previewItem.value = null
}

// ---------------------------------------------------------------- 缩略图（下载要带登录令牌，逐个下载为本地地址；只取不超过 5MB 的图片）

const THUMB_MAX = 5 * 1024 * 1024
const thumbs = ref({})
const thumbOf = (item) => (item.pending ? item.url : thumbs.value[item.id])
watch(
  list,
  async (all) => {
    if (!props.thumbnails) return
    for (const item of all) {
      if (!isImage(item) || thumbs.value[item.id] !== undefined || item.fileSize > THUMB_MAX) continue
      thumbs.value[item.id] = null
      try {
        const type = PREVIEW_TYPES[extOf(item.fileName)][1]
        thumbs.value[item.id] = URL.createObjectURL(new Blob([await downloadAttachment(item.id)], { type }))
      } catch {
        // 缩略图失败时显示占位图标，点击仍可预览、下载
      }
    }
  },
  { deep: true }
)

onBeforeUnmount(() => {
  closePreview()
  Object.values(thumbs.value).forEach((u) => u && URL.revokeObjectURL(u))
  pending.value.forEach((p) => p.url && URL.revokeObjectURL(p.url))
})

function formatSize(n) {
  if (n == null) return '-'
  if (n < 1024) return `${n} B`
  if (n < 1024 * 1024) return `${(n / 1024).toFixed(1)} KB`
  return `${(n / 1024 / 1024).toFixed(1)} MB`
}

defineExpose({
  flush,
  addFiles,
  reload: load,
  /** 附件个数（含待上传的） */
  count: computed(() => items.value.length)
})
</script>

<style scoped>
.upload-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.paste-zone {
  flex: 1 1 220px;
  padding: 2px 10px;
  border: 1px dashed var(--ant-color-border, #d9d9d9);
  border-radius: 6px;
  color: var(--ant-color-text-tertiary, #999);
  font-size: 12px;
  line-height: 22px;
  cursor: text;
  outline: none;
}
.paste-zone:focus,
.paste-zone.dragging {
  border-color: var(--ant-color-primary, #1677ff);
  color: var(--ant-color-primary, #1677ff);
}
.hint {
  color: var(--ant-color-text-tertiary, #999);
  font-size: 12px;
}
.danger {
  color: #ff4d4f;
}
.pending-tag {
  margin-left: 6px;
}
.thumb {
  width: 48px;
  height: 48px;
  object-fit: cover;
  border-radius: 4px;
  cursor: zoom-in;
}
.thumb-empty {
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--app-hover, #f5f5f5);
  color: var(--ant-color-text-tertiary, #999);
  font-size: 20px;
  cursor: default;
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
