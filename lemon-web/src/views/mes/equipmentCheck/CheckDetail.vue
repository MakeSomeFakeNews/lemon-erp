<template>
  <a-drawer v-model:open="visible" :title="detail ? `${detail.equipmentCode} ${detail.equipmentName}` : ''" width="min(720px, 100vw)">
    <template v-if="detail">
      <a-descriptions :column="{ xs: 1, sm: 2 }" size="small" class="block">
        <a-descriptions-item :label="$t('mes.eqCheck.checkTime')">{{ detail.createTime }}</a-descriptions-item>
        <a-descriptions-item :label="$t('mes.eqCheck.checker')">{{ detail.createByName }}</a-descriptions-item>
        <a-descriptions-item :label="$t('mes.eqCheck.result')"><DictTag type="mes_check_result" :value="detail.result" /></a-descriptions-item>
        <a-descriptions-item v-if="detail.maintenanceNo" :label="$t('mes.eqCheck.maintenanceNo')">{{ detail.maintenanceNo }}</a-descriptions-item>
        <a-descriptions-item v-if="detail.remark" :label="$t('common.field.remark')">{{ detail.remark }}</a-descriptions-item>
      </a-descriptions>
      <a-table row-key="id" size="small" class="block" :columns="columns" :data-source="detail.items" :pagination="false">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'name'">
            <div>{{ record.seq }}. {{ record.name }}</div>
            <div class="sub-text">{{ standardText(record, $t) }}</div>
          </template>
          <template v-else-if="column.key === 'value'">{{ record.checkValue == null ? '' : `${Number(record.checkValue)} ${record.unit || ''}` }}</template>
          <template v-else-if="column.key === 'result'"><DictTag type="mes_check_result" :value="record.result" /></template>
        </template>
      </a-table>
      <AttachmentPanel biz-type="mes_equipment_check" :biz-id="detail.id" :editable="userStore.hasPerm('mes:eqCheck:add')" thumbnails />
    </template>
  </a-drawer>
</template>

<script setup>
import { ref } from 'vue'
import { useI18n } from 'vue-i18n'
import AttachmentPanel from '@/components/AttachmentPanel.vue'
import DictTag from '@/components/DictTag.vue'
import { getEquipmentCheck } from '@/api/mes/equipmentCheck'
import { useDict } from '@/composables/useDict'
import { useUserStore } from '@/store/user'
import { standardText } from './check'

/** 点检记录详情：open(ID) */
const { t } = useI18n()
useDict('mes_check_result')
const userStore = useUserStore()
const visible = ref(false)
const detail = ref()
const columns = [
  { title: t('mes.eqCheck.item'), key: 'name' },
  { title: t('mes.eqCheck.value'), key: 'value', width: 110, align: 'right' },
  { title: t('mes.eqCheck.result'), key: 'result', width: 80 },
  { title: t('mes.eqCheck.note'), dataIndex: 'remark', width: 180 }
]
async function open(id) {
  detail.value = await getEquipmentCheck(id)
  visible.value = true
}
defineExpose({ open })
</script>

<style scoped>
.block {
  margin-bottom: 16px;
}
.sub-text {
  color: var(--app-text-3);
  font-size: 12px;
}
</style>
