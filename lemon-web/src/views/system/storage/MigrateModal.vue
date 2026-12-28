<template>
  <a-modal
    v-model:open="visible"
    :title="$t('system.storage.migrateTitle')"
    :mask-closable="!running"
    :closable="!running"
    :keyboard="!running"
    width="min(560px, 100vw)"
    @cancel="close"
  >
    <a-spin :spinning="loading">
      <p class="desc">{{ $t('system.storage.migrateDesc') }}</p>
      <template v-if="summary">
        <a-alert v-if="!summary.current" type="warning" show-icon :message="$t('system.storage.migrateNeedObject')" />
        <a-descriptions v-else :column="1" size="small" bordered>
          <a-descriptions-item :label="$t('system.storage.migrateTarget')">{{ summary.current }}</a-descriptions-item>
          <a-descriptions-item :label="$t('system.storage.migrate')">
            {{ $t('system.storage.migrateLocal', { attachments: summary.attachments, images: summary.images }) }}
          </a-descriptions-item>
        </a-descriptions>
      </template>
      <div v-if="started" class="progress">
        <a-progress :percent="percent" :status="running ? 'active' : finished ? 'success' : 'normal'" />
        <div class="sub-text">
          {{ running ? $t('system.storage.migrating') : '' }}
          {{ $t(finished ? 'system.storage.migrateDone' : 'system.storage.migrateProgress', { migrated, missing }) }}
        </div>
      </div>
    </a-spin>
    <template #footer>
      <a-button v-if="running" @click="stopped = true">{{ $t('system.storage.migrateStop') }}</a-button>
      <a-button v-else @click="close">{{ $t('common.action.close') }}</a-button>
      <a-button type="primary" :loading="running" :disabled="!summary?.current || finished" @click="start">
        {{ $t('system.storage.migrateStart') }}
      </a-button>
    </template>
  </a-modal>
</template>

<script setup>
import { computed, ref } from 'vue'
import { migrateStorage, migrationSummary } from '@/api/system/storage'

const emit = defineEmits(['done'])

const visible = ref(false)
const loading = ref(false)
const summary = ref(null)
const started = ref(false)
const running = ref(false)
const stopped = ref(false)
const finished = ref(false)
const migrated = ref(0)
const missing = ref(0)

const total = computed(() => (summary.value ? summary.value.attachments + summary.value.images : 0))
const percent = computed(() => {
  if (finished.value) return 100
  if (!total.value) return 0
  return Math.min(99, Math.floor(((migrated.value + missing.value) * 100) / total.value))
})

async function open() {
  visible.value = true
  started.value = finished.value = running.value = stopped.value = false
  migrated.value = missing.value = 0
  summary.value = null
  loading.value = true
  try {
    summary.value = await migrationSummary()
  } finally {
    loading.value = false
  }
}

/** 每次迁移一批，按返回的位置继续，直到完成或停止；失败时提示（请求拦截器）并停在当前位置，可再次开始 */
async function start() {
  started.value = running.value = true
  stopped.value = false
  let cursor = {}
  try {
    while (!stopped.value) {
      const r = await migrateStorage(cursor)
      migrated.value += r.migrated
      missing.value += r.missing
      cursor = { databaseTenantId: r.databaseTenantId, attachmentAfter: r.attachmentAfter, imageAfter: r.imageAfter }
      if (r.done) {
        finished.value = true
        emit('done')
        break
      }
    }
  } finally {
    running.value = false
  }
}

function close() {
  if (!running.value) visible.value = false
}

defineExpose({ open })
</script>

<style scoped>
.desc {
  color: var(--app-text-2);
}
.progress {
  margin-top: 16px;
}
.sub-text {
  margin-top: 4px;
  color: var(--app-text-3);
  font-size: 12px;
}
</style>
