<template>
  <SubPage :open="open" :title="editId ? $t('mes.dispatch.reassign') : $t('mes.dispatch.dispatch')" width="min(1200px, 100vw)" destroy-on-close @close="open = false">
    <a-alert type="info" show-icon class="tip" :message="$t('mes.dispatch.formTip')" />
    <a-table row-key="key" size="small" class="lines" :columns="columns" :data-source="lines" :pagination="false" :scroll="{ x: 1400 }">
      <template #bodyCell="{ column, record, index }">
        <template v-if="column.key === 'op'">
          <div>{{ record.woNo }} · {{ record.opSeq }} {{ record.opName }}</div>
          <div class="sub-text">{{ record.materialCode }} {{ record.materialName }}</div>
        </template>
        <IdentityUserSelect v-else-if="column.key === 'user'" v-model:value="record.userId" :label="record.userName" :placeholder="$t('mes.dispatch.user')" allow-clear class="full" />
        <DeptSelect v-else-if="column.key === 'dept'" v-model:value="record.deptId" :placeholder="$t('mes.dispatch.team')" class="full" />
        <EquipmentSelect v-else-if="column.key === 'equipment'" v-model:value="record.equipmentId" :label="record.equipmentName" :placeholder="$t('mes.woDocForm.optional')" class="full" />
        <template v-else-if="column.key === 'qty'">
          <a-input-number v-model:value="record.qty" :min="0" :precision="4" :status="over(record) ? 'error' : undefined" class="full" />
          <div class="sub-text" :class="{ danger: over(record) }">{{ $t('mes.dispatch.canDispatch', { n: formatQty(record.max) }) }}</div>
        </template>
        <ShiftSelect v-else-if="column.key === 'shift' && shiftsOf(record).length" v-model:value="record.shiftId" :shifts="shiftsOf(record)" :placeholder="$t('mes.woDocForm.optional')" />
        <a-date-picker v-else-if="column.key === 'planDate'" v-model:value="record.planDate" value-format="YYYY-MM-DD" class="full" />
        <a-input v-else-if="column.key === 'remark'" v-model:value="record.remark" :maxlength="255" />
        <template v-else-if="column.key === 'action'">
          <a-button type="link" size="small" :title="$t('mes.dispatch.split')" @click="split(index)"><SplitCellsOutlined /></a-button>
          <a-button type="link" danger size="small" :title="$t('common.action.delete')" @click="lines.splice(index, 1)"><DeleteOutlined /></a-button>
        </template>
      </template>
    </a-table>
    <template #footer>
      <div class="drawer-footer">
        <a-button @click="open = false">{{ $t('common.action.cancel') }}</a-button>
        <a-button type="primary" :loading="saving" :disabled="!lines.length" @click="submit">{{ $t('common.action.save') }}</a-button>
      </div>
    </template>
  </SubPage>
</template>

<script setup>
import { computed, ref } from 'vue'
import { message } from 'ant-design-vue'
import { DeleteOutlined, SplitCellsOutlined } from '@ant-design/icons-vue'
import { useI18n } from 'vue-i18n'
import SubPage from '@/components/SubPage.vue'
import IdentityUserSelect from '@/components/common/IdentityUserSelect.vue'
import DeptSelect from '@/components/fin/DeptSelect.vue'
import EquipmentSelect from '@/components/mes/EquipmentSelect.vue'
import ShiftSelect from '@/components/mes/ShiftSelect.vue'
import { formatQty, rowKey, today } from '@/components/wms/wms'
import { listShifts } from '@/api/mes/base'
import { addDispatch, dispatchCandidates, updateDispatch } from '@/api/mes/dispatch'

/** 派工表单：openCreate(工序列表) 每道工序一行，可拆分派给多人；openEdit(派工单) 改派、改数量和日期 */
const emit = defineEmits(['success'])
const { t } = useI18n()
const open = ref(false)
const saving = ref(false)
const editId = ref()
const lines = ref([])

/** 工作中心勾选的班次 */
const shifts = ref([])
const shiftsOf = (l) => shifts.value.filter((s) => (l.shiftIds || '').split(',').includes(String(s.id)))
const loadShifts = async () => (shifts.value = await listShifts())
const columns = computed(() => [
  { title: t('mes.dispatch.woOp'), key: 'op', width: 230 },
  { title: t('mes.dispatch.user'), key: 'user', width: 160 },
  { title: t('mes.dispatch.team'), key: 'dept', width: 160 },
  { title: t('mes.dispatch.equipment'), key: 'equipment', width: 170 },
  { title: t('common.field.quantity'), key: 'qty', width: 140 },
  { title: t('mes.dispatch.planDate'), key: 'planDate', width: 140 },
  ...(lines.value.some((l) => shiftsOf(l).length) ? [{ title: t('mes.shift.shift'), key: 'shift', width: 160 }] : []),
  { title: t('common.field.remark'), key: 'remark', width: 160 },
  ...(editId.value ? [] : [{ title: '', key: 'action', width: 80, fixed: 'right' }])
])

const total = (opId) => lines.value.filter((l) => l.opId === opId).reduce((sum, l) => sum + Number(l.qty || 0), 0)
const over = (l) => total(l.opId) > Number(l.max) + 1e-6

async function openCreate(ops) {
  await loadShifts()
  editId.value = undefined
  lines.value = ops.map((o) => ({
    ...o, key: rowKey(), max: Number(o.availableQty), qty: Number(o.availableQty), planDate: o.planStart && o.planStart > today() ? o.planStart : today(), remark: ''
  }))
  open.value = true
}

async function openEdit(d) {
  editId.value = d.id
  await loadShifts()
  // 最多可改到：已完成 + 本单未完成 + 工序还没有派的数量
  const op = (await dispatchCandidates({ keyword: d.woNo })).find((c) => c.opId === d.opId)
  lines.value = [{ ...d, key: rowKey(), qty: Number(d.qty), max: Math.max(Number(d.qty), Number(d.goodQty) + Number(d.scrapQty)) + Math.max(Number(op?.availableQty || 0), 0) }]
  open.value = true
}

function split(index) {
  const row = lines.value[index]
  const left = Math.max(Number(row.max) - total(row.opId), 0)
  lines.value.splice(index + 1, 0, { ...row, key: rowKey(), qty: left || undefined, userId: undefined, userName: undefined, deptId: undefined, equipmentId: undefined, equipmentName: undefined, shiftId: undefined })
}

async function submit() {
  if (lines.value.some((l) => !(Number(l.qty) > 0))) return message.warning(t('mes.dispatch.qtyRequired'))
  if (lines.value.some((l) => !l.userId && !l.deptId && !l.equipmentId)) return message.warning(t('mes.dispatch.assigneeRequired'))
  if (lines.value.some(over)) return message.warning(t('mes.dispatch.overQty'))
  saving.value = true
  try {
    const items = lines.value.map((l) => ({
      woId: l.woId, opId: l.opId, userId: l.userId ?? null, deptId: l.deptId ?? null, equipmentId: l.equipmentId ?? null, qty: l.qty, planDate: l.planDate || null, shiftId: l.shiftId ?? null, remark: l.remark || null
    }))
    if (editId.value) await updateDispatch(editId.value, items[0])
    else await addDispatch({ items })
    message.success(t('mes.dispatch.saved'))
    open.value = false
    emit('success')
  } finally {
    saving.value = false
  }
}

defineExpose({ openCreate, openEdit })
</script>

<style scoped>
.tip {
  margin-bottom: 16px;
}
.full {
  width: 100%;
}
.lines :deep(.ant-table-cell) {
  vertical-align: top;
}
.sub-text {
  color: var(--app-text-3);
  font-size: 12px;
}
.danger {
  color: var(--status-critical);
}
</style>
