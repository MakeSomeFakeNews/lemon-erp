<template>
  <a-table row-key="id" size="small" :columns="columns" :data-source="reports" :pagination="false">
    <template #bodyCell="{ column, record }">
      <template v-if="column.key === 'op'">{{ record.opSeq }} {{ record.opName }}</template>
      <template v-else-if="['goodQty', 'scrapQty', 'hours'].includes(column.key)">{{ formatQty(record[column.key]) }}</template>
      <template v-else-if="column.key === 'operator'"><a-tag v-if="record.outsourceLogId" color="orange" :bordered="false">{{ $t('mes.opOutsource.outsourced') }}</a-tag><template v-else>{{ record.operatorName || record.createByName }}</template></template>
      <template v-else-if="column.key === 'pieceWage'">{{ record.pieceWage != null ? baseMoney.symbol + formatQty(record.pieceWage) : '-' }}</template>
      <template v-else-if="column.key === 'equipment'">
        {{ record.equipmentName || '-' }}
        <div v-if="record.moldCode" class="sub-text">{{ $t('mes.wo.moldShots', { code: record.moldCode, shots: record.shots }) }}</div>
      </template>
      <template v-else-if="column.key === 'action'">
        <TableActions :actions="[{ key: 'revoke', label: $t('mes.wo.revokeReport'), icon: UndoOutlined, danger: true, show: !record.outsourceLogId, onClick: () => revoke(record) }]" />
      </template>
    </template>
  </a-table>
</template>

<script setup>
import { baseMoney } from '@/utils/baseCurrency'
import { useI18n } from 'vue-i18n'
import { computed } from 'vue'
import { UndoOutlined } from '@ant-design/icons-vue'
import { revokeReport } from '@/api/mes/wo'
import TableActions from '@/components/common/TableActions.vue'
import { actionColumn } from '@/components/common/tableActions'
import { formatQty } from '@/components/wms/wms'
import { useAction } from '@/composables/useAction'
import { WorkOrderStatus } from '@/constants/enums'
import { useUserStore } from '@/store/user'

/** 工单详情 - 报工记录：未完工的工单可以撤销报错的记录 */
const props = defineProps({ detail: { type: Object, required: true }, reports: { type: Array, default: () => [] } })
const emit = defineEmits(['revoked'])
const { t } = useI18n()
const userStore = useUserStore()

const canRevoke = computed(
  () => userStore.hasPerm('mes:wo:reportRevoke') && [WorkOrderStatus.RELEASED, WorkOrderStatus.STARTED].includes(props.detail.status)
)
const revoke = useAction((r) => revokeReport(props.detail.id, r.id), {
  confirm: (r) => ({
    title: t('mes.wo.revokeReportConfirm', { op: `${r.opSeq} ${r.opName}`, good: formatQty(r.goodQty), scrap: formatQty(r.scrapQty) }),
    content: t('mes.wo.revokeReportContent')
  }),
  successKey: 'mes.wo.reportRevoked',
  reload: () => emit('revoked')
})

const columns = computed(() => [
  { title: t('common.field.date'), dataIndex: 'reportDate', width: 110 },
  ...(props.reports.some((r) => r.shiftName) ? [{ title: t('mes.shift.shift'), dataIndex: 'shiftName', width: 80 }] : []),
  { title: t('mes.wo.op'), key: 'op', width: 140 },
  { title: t('mes.wo.good'), key: 'goodQty', width: 80, align: 'right' },
  { title: t('mes.wo.scrap'), key: 'scrapQty', width: 80, align: 'right' },
  { title: t('mes.wo.hours'), key: 'hours', width: 80, align: 'right' },
  { title: t('mes.wo.operator'), key: 'operator', width: 100 },
  { title: t('mes.wo.pieceWage'), key: 'pieceWage', width: 100, align: 'right' },
  { title: t('mes.wo.equipmentMold'), key: 'equipment', width: 160 },
  { title: t('common.field.remark'), dataIndex: 'remark', ellipsis: true },
  ...(canRevoke.value ? [actionColumn(1, [t('mes.wo.revokeReport')])] : [])
])
</script>

<style scoped>
.sub-text {
  color: var(--app-text-3);
  font-size: 12px;
}
</style>
