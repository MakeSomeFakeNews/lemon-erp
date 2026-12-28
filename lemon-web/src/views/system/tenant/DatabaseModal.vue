<template>
  <a-modal v-model:open="visible" :title="$t('system.tenant.databaseTitle', { name: tenant.name })" :width="720" destroy-on-close @cancel="reset">
    <a-alert type="info" show-icon class="tip" :message="$t('system.tenant.databaseTip')" />
    <MigrationProgress v-if="running" :state="info.state" />
    <a-alert v-else-if="info.residual" type="warning" show-icon class="tip" :message="$t('system.tenant.residual')">
      <template #action>
        <a-popconfirm :title="$t('system.tenant.purgeConfirm')" ok-type="danger" @confirm="purge">
          <a-button v-perm="'sys:tenant:remove'" size="small" danger>{{ $t('system.tenant.purge') }}</a-button>
        </a-popconfirm>
      </template>
    </a-alert>
    <a-spin :spinning="loading">
      <a-form ref="formRef" :model="form" layout="vertical">
        <a-row :gutter="16">
          <DatabaseFields :model="form" saved />
        </a-row>
      </a-form>
    </a-spin>
    <template #footer>
      <a-tooltip :title="$t('system.tenant.syncTip')">
        <a-button :loading="syncing" @click="sync">{{ $t('system.tenant.sync') }}</a-button>
      </a-tooltip>
      <a-button @click="close">{{ $t('common.action.cancel') }}</a-button>
      <a-button type="primary" :loading="saving" :disabled="loading || running" @click="save">{{ $t('common.action.save') }}</a-button>
    </template>
  </a-modal>
</template>

<script setup>
import { ref } from 'vue'
import { message } from 'ant-design-vue'
import { useI18n } from 'vue-i18n'
import { getTenant, purgeMigratedTenant, syncTenant, updateTenantDatabase } from '@/api/system/tenant'
import { TenantMigrationStatus } from '@/constants/enums'
import DatabaseFields from './DatabaseFields.vue'
import MigrationProgress from './MigrationProgress.vue'
import { useMigration } from './useMigration'
import { emptyDatabase } from './database'

const { t } = useI18n()
const visible = ref(false)
const loading = ref(false)
const saving = ref(false)
const syncing = ref(false)
const tenant = ref({})
const form = ref(emptyDatabase())
const formRef = ref()
const { info, running, load: loadMigration, reset } = useMigration((state) => {
  if (state.status === TenantMigrationStatus.DONE) message.success(t('system.tenant.purgeDone'))
  else message.error(t('system.tenant.purgeFailed', { message: state.message }))
})

async function open(record) {
  tenant.value = record
  form.value = emptyDatabase()
  visible.value = loading.value = true
  try {
    const [detail] = await Promise.all([getTenant(record.id), loadMigration(record.id)])
    form.value = { ...emptyDatabase(), ...detail.database }
  } finally {
    loading.value = false
  }
}

async function save() {
  await formRef.value.validate()
  saving.value = true
  try {
    await updateTenantDatabase(tenant.value.id, form.value)
    message.success(t('common.msg.saveSuccess'))
    close()
  } finally {
    saving.value = false
  }
}

/** 清理共享数据库中迁移前的旧数据 */
async function purge() {
  await purgeMigratedTenant(tenant.value.id)
  await loadMigration(tenant.value.id)
}

function close() {
  visible.value = false
  reset()
}

async function sync() {
  syncing.value = true
  try {
    await syncTenant(tenant.value.id)
    message.success(t('system.tenant.syncDone'))
  } finally {
    syncing.value = false
  }
}

defineExpose({ open })
</script>

<style scoped>
.tip {
  margin-bottom: 16px;
}
</style>
