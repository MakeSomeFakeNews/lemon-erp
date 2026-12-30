<template>
  <a-modal v-model:open="visible" :title="$t('mes.eqCheck.setupTitle', { name: equipment?.name || '' })" width="min(1040px, 100vw)" :confirm-loading="saving" @ok="submit">
    <div class="toolbar">
      <span class="sub-text">{{ $t('mes.eqCheck.setupTip') }}</span>
      <a-space>
        <EquipmentSelect v-model:value="copyFrom" :placeholder="$t('mes.eqCheck.copyFrom')" class="copy" />
        <a-button :disabled="!copyFrom" @click="copy">{{ $t('mes.eqCheck.copy') }}</a-button>
      </a-space>
    </div>
    <a-table row-key="key" size="small" :columns="columns" :data-source="rows" :pagination="false" :scroll="{ x: 940, y: 420 }">
      <template #bodyCell="{ column, record, index }">
        <template v-if="column.key === 'seq'">{{ index + 1 }}</template>
        <a-input v-else-if="column.key === 'name'" v-model:value="record.name" :maxlength="64" />
        <a-select v-else-if="column.key === 'method'" v-model:value="record.method" :options="methods" class="full" />
        <a-input v-else-if="column.key === 'standard'" v-model:value="record.standard" :maxlength="255" :placeholder="$t('mes.eqCheck.standardPh')" />
        <template v-else-if="column.key === 'limit'">
          <a-input-group v-if="record.method === CheckMethod.NUMBER" compact>
            <a-input-number v-model:value="record.lowerLimit" :placeholder="$t('mes.eqCheck.lower')" class="limit" />
            <a-input-number v-model:value="record.upperLimit" :placeholder="$t('mes.eqCheck.upper')" class="limit" />
            <a-input v-model:value="record.unit" :maxlength="16" :placeholder="$t('mes.eqCheck.unit')" class="unit" />
          </a-input-group>
          <span v-else class="sub-text">{{ $t('mes.eqCheck.normal') }} / {{ $t('mes.eqCheck.abnormal') }}</span>
        </template>
        <template v-else-if="column.key === 'action'">
          <a-button type="link" size="small" :disabled="!index" @click="rows.splice(index - 1, 0, rows.splice(index, 1)[0])"><ArrowUpOutlined /></a-button>
          <a-button type="link" danger size="small" @click="rows.splice(index, 1)"><DeleteOutlined /></a-button>
        </template>
      </template>
    </a-table>
    <a-button type="dashed" block class="add" @click="rows.push(row())"><template #icon><PlusOutlined /></template>{{ $t('mes.eqCheck.addItem') }}</a-button>
  </a-modal>
</template>

<script setup>
import { ref } from 'vue'
import { message } from 'ant-design-vue'
import { ArrowUpOutlined, DeleteOutlined, PlusOutlined } from '@ant-design/icons-vue'
import { useI18n } from 'vue-i18n'
import EquipmentSelect from '@/components/mes/EquipmentSelect.vue'
import { rowKey } from '@/components/wms/wms'
import { checkItems, saveCheckItems } from '@/api/mes/equipmentCheck'
import { CheckMethod } from '@/constants/enums'

/** 设备的点检项目：open(设备)，可从其他设备复制；清空后设备不需要点检 */
const { t } = useI18n()
const visible = ref(false)
const saving = ref(false)
const equipment = ref()
const rows = ref([])
const copyFrom = ref()
const methods = Object.values(CheckMethod).map((v) => ({ value: v, label: t(`mes.eqCheck.method.${v}`) }))
const columns = [
  { title: '', key: 'seq', width: 40 },
  { title: t('mes.eqCheck.item'), key: 'name', width: 180 },
  { title: t('mes.eqCheck.methodCol'), key: 'method', width: 170 },
  { title: t('mes.eqCheck.standard'), key: 'standard', width: 220 },
  { title: t('mes.eqCheck.limit'), key: 'limit', width: 250 },
  { title: '', key: 'action', width: 80 }
]
const n = (v) => (v == null ? undefined : Number(v))
const row = (i = {}) => ({ key: rowKey(), name: i.name || '', method: i.method || CheckMethod.JUDGE, standard: i.standard || '', lowerLimit: n(i.lowerLimit), upperLimit: n(i.upperLimit), unit: i.unit || '' })

async function open(record) {
  equipment.value = record
  copyFrom.value = undefined
  rows.value = (await checkItems(record.id)).map(row)
  visible.value = true
}
async function copy() {
  const items = await checkItems(copyFrom.value)
  if (!items.length) return message.warning(t('mes.eqCheck.copyEmpty'))
  rows.value = [...rows.value.filter((r) => r.name.trim()), ...items.filter((i) => !rows.value.some((r) => r.name.trim() === i.name)).map(row)]
}
async function submit() {
  if (rows.value.some((r) => !r.name.trim())) return message.warning(t('mes.eqCheck.nameRequired'))
  saving.value = true
  try {
    await saveCheckItems(equipment.value.id, rows.value.map((r) => ({
      name: r.name.trim(), method: r.method, standard: r.standard || null, lowerLimit: r.lowerLimit ?? null, upperLimit: r.upperLimit ?? null, unit: r.unit || null
    })))
    message.success(t('common.msg.saveSuccess'))
    visible.value = false
  } finally {
    saving.value = false
  }
}
defineExpose({ open })
</script>

<style scoped>
.toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  margin-bottom: 12px;
}
.copy {
  width: 220px;
}
.full {
  width: 100%;
}
.limit {
  width: 36%;
}
.unit {
  width: 28%;
}
.add {
  margin-top: 8px;
}
.sub-text {
  color: var(--app-text-3);
  font-size: 12px;
}
</style>
