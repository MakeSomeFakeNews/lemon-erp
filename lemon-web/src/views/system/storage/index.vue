<template>
  <div class="table-page">
    <a-card :bordered="false" class="page-card">
      <a-alert type="info" show-icon :message="currentText" :description="$t('system.storage.switchTip')">
        <template #action>
          <a-button v-if="current" v-perm="'sys:storage:edit'" size="small" @click="toLocal">{{ $t('system.storage.useLocal') }}</a-button>
        </template>
      </a-alert>
    </a-card>

    <a-card :bordered="false" class="page-card table-card">
      <TableToolbar v-model:size="size" v-model:checked="checked" :columns="columns" @refresh="load">
        <a-button v-perm="'sys:storage:add'" type="primary" @click="formDrawer.open()">
          <template #icon><PlusOutlined /></template>{{ $t('system.storage.add') }}
        </a-button>
        <a-button v-perm="'sys:storage:migrate'" @click="migrateModal.open()">
          <template #icon><CloudSyncOutlined /></template>{{ $t('system.storage.migrate') }}
        </a-button>
      </TableToolbar>

      <a-table
        row-key="id"
        :size="size"
        :columns="visibleColumns"
        :data-source="list"
        :loading="loading"
        :pagination="false"
        :scroll="{ x: scrollX, y: '100%' }"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'name'">
            {{ record.name }}
            <a-tag v-if="record.isDefault" color="green" class="current-tag">{{ $t('system.storage.current') }}</a-tag>
          </template>
          <template v-else-if="column.key === 'vendor'">{{ $t(`system.storage.vendors.${record.vendor}`) }}</template>
          <template v-else-if="column.key === 'used'">
            <a-tag :color="record.used ? 'blue' : 'default'">{{ record.used ? $t('system.storage.used') : $t('system.storage.unused') }}</a-tag>
          </template>
          <template v-else-if="column.key === 'action'">
            <TableActions
              :actions="[
                { type: 'edit', perm: 'sys:storage:edit', onClick: () => formDrawer.open(record) },
                {
                  key: 'current',
                  label: $t('system.storage.setCurrent'),
                  icon: CheckCircleOutlined,
                  perm: 'sys:storage:edit',
                  disabled: record.isDefault,
                  onClick: () => setCurrent(record)
                },
                {
                  type: 'delete',
                  perm: 'sys:storage:remove',
                  disabled: record.isDefault || record.used,
                  tip: record.isDefault ? $t('system.storage.deleteCurrentTip') : record.used ? $t('system.storage.deleteUsedTip') : undefined,
                  confirm: $t('system.storage.confirmDelete', { name: record.name }),
                  onClick: () => remove(record.id)
                }
              ]"
            />
          </template>
        </template>
      </a-table>
    </a-card>

    <StorageFormDrawer ref="formDrawer" @saved="load" />
    <MigrateModal ref="migrateModal" @done="load" />
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { CheckCircleOutlined, CloudSyncOutlined, PlusOutlined } from '@ant-design/icons-vue'
import TableToolbar from '@/components/TableToolbar.vue'
import TableActions from '@/components/common/TableActions.vue'
import { actionColumn } from '@/components/common/tableActions'
import { useColumns } from '@/composables/useColumns'
import { useAction } from '@/composables/useAction'
import { deleteStorage, listStorage, setCurrentStorage, useLocalStorage } from '@/api/system/storage'
import StorageFormDrawer from './StorageFormDrawer.vue'
import MigrateModal from './MigrateModal.vue'

const { t } = useI18n()
const columns = [
  { title: t('system.storage.name'), key: 'name', dataIndex: 'name', width: 200 },
  { title: t('system.storage.vendor'), key: 'vendor', width: 140 },
  { title: t('system.storage.endpoint'), dataIndex: 'endpoint', width: 240, ellipsis: true },
  { title: t('system.storage.bucket'), dataIndex: 'bucket', width: 160, ellipsis: true },
  { title: t('system.storage.pathPrefix'), dataIndex: 'pathPrefix', width: 110 },
  { title: t('system.storage.publicDomain'), dataIndex: 'publicDomain', width: 200, ellipsis: true },
  { title: t('system.storage.accessKey'), dataIndex: 'accessKey', width: 160, ellipsis: true },
  { title: t('system.storage.secretKey'), dataIndex: 'secretKeyMask', width: 140 },
  { title: t('system.storage.attachmentCount'), dataIndex: 'attachmentCount', width: 90, align: 'right' },
  { title: t('common.field.status'), key: 'used', width: 90 },
  { title: t('common.field.remark'), dataIndex: 'remark', ellipsis: true },
  actionColumn(3, [t('common.action.edit'), t('system.storage.setCurrent')])
]
const { checked, visibleColumns, scrollX } = useColumns(columns, 'system-storage')
const size = ref('middle')
const list = ref([])
const loading = ref(false)
const formDrawer = ref()
const migrateModal = ref()

const current = computed(() => list.value.find((c) => c.isDefault))
const currentText = computed(() =>
  current.value ? t('system.storage.currentObject', { name: current.value.name }) : t('system.storage.currentLocal')
)

async function load() {
  loading.value = true
  try {
    list.value = await listStorage()
  } finally {
    loading.value = false
  }
}
onMounted(load)

const setCurrent = useAction((record) => setCurrentStorage(record.id), {
  confirm: (record) => t('system.storage.setCurrentConfirm', { name: record.name }),
  successKey: 'system.storage.switched',
  reload: () => load()
})
const toLocal = useAction(useLocalStorage, {
  confirm: () => t('system.storage.useLocalConfirm'),
  successKey: 'system.storage.switched',
  reload: () => load()
})
const remove = useAction(deleteStorage, { successKey: 'common.msg.deleteSuccess', reload: () => load() })
</script>

<style scoped>
.current-tag {
  margin-left: 6px;
}
</style>
