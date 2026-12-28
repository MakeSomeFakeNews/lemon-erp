<template>
  <a-modal v-model:open="visible" :title="$t('system.tenant.migrateTitle', { name: tenant.name })" :width="720" destroy-on-close @cancel="reset">
    <a-alert type="warning" show-icon class="tip" :message="$t('system.tenant.migrateTip')" />
    <a-alert v-if="failed" type="error" show-icon class="tip" :message="$t('system.tenant.migrateFailed', { message: info.state.message })" />
    <a-alert v-else-if="finished" type="success" show-icon class="tip" :message="$t('system.tenant.migrateDone')" />
    <MigrationProgress v-if="running" :state="info.state" />
    <a-form v-else-if="!finished" ref="formRef" :model="form" layout="vertical">
      <a-row :gutter="16">
        <DatabaseFields :model="form" />
      </a-row>
    </a-form>
    <template #footer>
      <a-button @click="close">{{ $t(running || finished ? 'common.action.close' : 'common.action.cancel') }}</a-button>
      <a-popconfirm v-if="!running && !finished" :title="$t('system.tenant.migrateConfirm')" @confirm="start">
        <a-button type="primary" :loading="starting">{{ $t('system.tenant.migrateStart') }}</a-button>
      </a-popconfirm>
    </template>
  </a-modal>
</template>

<script setup>
import { computed, ref } from 'vue'
import { migrateTenant } from '@/api/system/tenant'
import { TenantMigrationStatus } from '@/constants/enums'
import DatabaseFields from './DatabaseFields.vue'
import MigrationProgress from './MigrationProgress.vue'
import { emptyDatabase } from './database'
import { useMigration } from './useMigration'

const emit = defineEmits(['done'])

const visible = ref(false)
const starting = ref(false)
const tenant = ref({})
const form = ref(emptyDatabase())
const formRef = ref()
const { info, running, load, reset } = useMigration(() => emit('done'))
const failed = computed(() => info.value.state?.status === TenantMigrationStatus.FAILED)
const finished = computed(() => info.value.state?.status === TenantMigrationStatus.DONE)

async function open(record) {
  tenant.value = record
  form.value = emptyDatabase()
  visible.value = true
  await load(record.id)
}

async function start() {
  await formRef.value.validate()
  starting.value = true
  try {
    await migrateTenant(tenant.value.id, form.value)
    await load(tenant.value.id)
  } finally {
    starting.value = false
  }
}

/** 关闭后迁移继续在后台执行，再次打开可查看进度 */
function close() {
  visible.value = false
  reset()
}

defineExpose({ open })
</script>

<style scoped>
.tip {
  margin-bottom: 16px;
}
</style>
