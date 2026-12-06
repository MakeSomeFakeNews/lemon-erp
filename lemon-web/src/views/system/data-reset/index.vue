<template>
  <div class="data-reset-page">
    <a-card :bordered="false" class="page-card">
      <template #title>{{ $t('system.dataReset.title') }}</template>
      <template #extra>
        <span class="sub-text">{{ $t('system.dataReset.subtitle') }}</span>
      </template>
      <div v-if="!info" class="page-spin"><a-spin /></div>
      <div v-else class="reset-body">
        <a-alert type="error" show-icon :message="$t('system.dataReset.warning')" :description="$t('system.dataReset.warningDesc')" />

        <div class="section-title">{{ $t('system.dataReset.scope') }}</div>
        <a-radio-group v-model:value="scope" class="scope-group">
          <a-radio v-for="s in scopes" :key="s.value" :value="s.value" class="scope-item">
            <div class="scope-label">{{ s.label }}</div>
            <div class="sub-text">{{ s.desc }}</div>
          </a-radio>
        </a-radio-group>

        <div class="section-title">{{ $t('system.dataReset.keepTitle') }}</div>
        <div class="sub-text">{{ $t('system.dataReset.keepDesc') }}</div>

        <div class="section-title">{{ $t('system.dataReset.notesTitle') }}</div>
        <ul class="notes sub-text">
          <li>{{ $t('system.dataReset.noteSessions', { n: info.otherSessions }) }}</li>
          <li>{{ $t('system.dataReset.noteBatch') }}</li>
          <li>{{ $t('system.dataReset.noteLog') }}</li>
          <li v-if="info.tenantEnabled">{{ $t('system.dataReset.noteTenant') }}</li>
        </ul>

        <div class="actions">
          <a-tooltip :title="info.admin ? '' : $t('system.dataReset.adminOnly')">
            <a-button v-perm="'sys:dataReset:execute'" type="primary" danger :disabled="!info.admin" @click="openConfirm">
              {{ $t('system.dataReset.start') }}
            </a-button>
          </a-tooltip>
        </div>

        <a-result v-if="result" status="success" class="result" :title="$t('system.dataReset.done')"
          :sub-title="$t('system.dataReset.doneDesc', { rows: result.totalRows, seconds: (result.durationMillis / 1000).toFixed(1), n: result.kickedSessions })">
          <template #extra>
            <a-button type="primary" @click="reloadPage">{{ $t('system.dataReset.reload') }}</a-button>
          </template>
          <a-collapse v-if="result.tables.length" ghost>
            <a-collapse-panel key="tables" :header="$t('system.dataReset.detail', { n: result.tables.length })">
              <a-table :data-source="result.tables" :columns="tableColumns" :pagination="false" row-key="name" size="small" :scroll="{ y: 320 }" />
            </a-collapse-panel>
          </a-collapse>
        </a-result>
      </div>
    </a-card>

    <a-modal v-model:open="confirmOpen" :title="$t('system.dataReset.confirmTitle')" :mask-closable="false" :closable="!running" :keyboard="!running">
      <a-alert type="warning" show-icon :message="$t('system.dataReset.confirmScope', { scope: scopeLabel })" class="mb" />
      <a-form layout="vertical">
        <a-form-item :label="$t('system.dataReset.confirmInput', { text: info?.confirmText })" required>
          <a-input v-model:value="confirmText" :placeholder="info?.confirmText" :disabled="running" autocomplete="off" />
        </a-form-item>
        <a-form-item :label="$t('system.dataReset.password')" required>
          <a-input-password v-model:value="password" :disabled="running" autocomplete="current-password" @press-enter="submit" />
        </a-form-item>
      </a-form>
      <div v-if="running" class="sub-text">{{ $t('system.dataReset.running') }}</div>
      <template #footer>
        <a-button :disabled="running" @click="confirmOpen = false">{{ $t('common.action.cancel') }}</a-button>
        <a-button type="primary" danger :loading="running" :disabled="!canSubmit" @click="submit">{{ $t('system.dataReset.confirmOk') }}</a-button>
      </template>
    </a-modal>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { message } from 'ant-design-vue'
import { useI18n } from 'vue-i18n'
import { getDataResetInfo, resetData } from '@/api/system/dataReset'
import { TenantResetScope } from '@/constants/enums'

/** 账套初始化：选择清理范围，输入确认文字（SaaS 为租户名称）和本人密码后执行，完成后显示各表删除的行数 */
const { t } = useI18n()
const info = ref(null)
const scope = ref(TenantResetScope.BUSINESS)
const confirmOpen = ref(false)
const confirmText = ref('')
const password = ref('')
const running = ref(false)
const result = ref(null)

const scopes = computed(() => [
  { value: TenantResetScope.BUSINESS, label: t('system.dataReset.scopeBusiness'), desc: t('system.dataReset.scopeBusinessDesc') },
  { value: TenantResetScope.ALL, label: t('system.dataReset.scopeAll'), desc: t('system.dataReset.scopeAllDesc') }
])
const scopeLabel = computed(() => scopes.value.find((s) => s.value === scope.value)?.label)
const canSubmit = computed(() => !!info.value && confirmText.value.trim() === info.value.confirmText && !!password.value)
const tableColumns = computed(() => [
  { title: t('system.dataReset.table'), dataIndex: 'name' },
  { title: t('system.dataReset.rows'), dataIndex: 'rows', width: 140, align: 'right' }
])

async function load() {
  info.value = await getDataResetInfo()
}
onMounted(load)

function openConfirm() {
  confirmText.value = ''
  password.value = ''
  confirmOpen.value = true
}

async function submit() {
  if (!canSubmit.value || running.value) return
  running.value = true
  try {
    result.value = await resetData({ scope: scope.value, confirmText: confirmText.value.trim(), password: password.value })
    confirmOpen.value = false
    message.success(t('system.dataReset.done'))
    load()
  } finally {
    running.value = false
    password.value = ''
  }
}

/** 基础资料、字典等前端缓存随页面重新加载 */
function reloadPage() {
  window.location.reload()
}
</script>

<style scoped>
.reset-body {
  max-width: 880px;
}
.section-title {
  font-weight: 500;
  margin: 20px 0 8px;
}
.scope-group {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.scope-item {
  align-items: flex-start;
  white-space: normal;
}
.scope-label {
  font-weight: 500;
}
.notes {
  padding-left: 18px;
  margin: 0;
  line-height: 1.9;
}
.actions {
  margin-top: 24px;
}
.result {
  padding: 24px 0 0;
}
.mb {
  margin-bottom: 16px;
}
</style>
