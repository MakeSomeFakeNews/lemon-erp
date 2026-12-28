<template>
  <SubPage :open="open" :title="detail ? $t('mes.opOutsource.detailTitle', { no: detail.orderNo }) : ''" @close="open = false">
    <template v-if="detail" #extra>
      <a-space>
        <DictTag type="mes_op_outsource_status" :value="detail.status" />
        <a-button @click="print"><template #icon><PrinterOutlined /></template>{{ $t('common.action.print') }}</a-button>
        <a-button v-if="detail.flowInstanceId" @click="flowOpen = true">{{ $t('mes.ecn.flowRecord') }}</a-button>
        <template v-if="detail.status === OpOutsourceStatus.DRAFT">
          <a-button v-perm="'mes:opOutsource:add'" @click="emit('edit', detail)">{{ $t('common.action.edit') }}</a-button>
          <a-button v-perm="'mes:opOutsource:add'" type="primary" @click="submit(detail.id)">{{ $t('common.action.submit') }}</a-button>
        </template>
        <template v-if="detail.status === OpOutsourceStatus.EXECUTING">
          <a-button v-perm="'mes:opOutsource:add'" danger @click="close(detail.id)">{{ $t('common.action.close') }}</a-button>
          <a-button v-perm="'mes:opOutsource:move'" @click="moveRef.open(detail, 'send')">{{ $t('mes.opOutsource.send') }}</a-button>
          <a-button v-perm="'mes:opOutsource:move'" type="primary" @click="moveRef.open(detail, 'receive')">{{ $t('mes.opOutsource.receive') }}</a-button>
        </template>
      </a-space>
    </template>
    <template v-if="detail">
      <a-descriptions :column="{ xs: 1, sm: 2, lg: 4 }" size="small" class="block">
        <a-descriptions-item :label="$t('mes.opOutsource.processor')">{{ detail.supplierName }}</a-descriptions-item>
        <a-descriptions-item :label="$t('mes.opOutsource.orderDate')">{{ detail.orderDate }}</a-descriptions-item>
        <a-descriptions-item :label="$t('mes.opOutsource.dueDate')"><span :class="{ danger: detail.overdue }">{{ detail.dueDate || '-' }}</span></a-descriptions-item>
        <a-descriptions-item :label="$t('mes.opOutsource.amount')">{{ money(detail.totalAmount) }}</a-descriptions-item>
        <a-descriptions-item :label="$t('mes.wo.preparedBy')">{{ detail.createByName }} {{ detail.createTime }}</a-descriptions-item>
        <a-descriptions-item v-if="detail.remark" :label="$t('common.field.remark')">{{ detail.remark }}</a-descriptions-item>
      </a-descriptions>
      <div class="section-title">{{ $t('mes.opOutsource.items') }}</div>
      <a-table row-key="id" size="small" class="block" :columns="itemColumns" :data-source="detail.items" :pagination="false" :scroll="{ x: 1180 }">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'op'">
            {{ record.opSeq }} {{ record.opName }}
            <a-tag v-if="record.outsourceQc === 1" color="purple" :bordered="false">{{ $t('mes.opOutsource.qc') }}</a-tag>
          </template>
          <template v-else-if="column.key === 'material'">{{ record.materialCode }} {{ record.materialName }}</template>
          <template v-else-if="column.key === 'price'">{{ formatQty(record.price) }}</template>
          <template v-else-if="QTY_KEYS.includes(column.key)">{{ formatQty(record[column.key]) }}</template>
        </template>
      </a-table>
      <div class="section-title">{{ $t('mes.opOutsource.logs') }}</div>
      <a-table row-key="id" size="small" class="block" :columns="logColumns" :data-source="detail.logs" :pagination="false" :scroll="{ x: 1230 }">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'kind'"><DictTag type="mes_op_outsource_move" :value="record.kind" /></template>
          <template v-else-if="column.key === 'op'">{{ record.woNo }} · {{ record.opSeq }} {{ record.opName }}</template>
          <template v-else-if="column.key === 'qty'">{{ formatQty(record.qty) }}</template>
          <template v-else-if="column.key === 'result'">
            <template v-if="record.kind === OpOutsourceMove.RECEIVE">{{ $t('mes.opOutsource.resultText', { good: formatQty(record.goodQty), scrap: formatQty(record.scrapQty), returned: formatQty(record.returnedQty) }) }}</template>
            <a-tag v-if="Number(record.checkingQty)" color="blue" :bordered="false">{{ $t('mes.opOutsource.checkingN', { n: formatQty(record.checkingQty) }) }}</a-tag>
          </template>
          <template v-else-if="column.key === 'amount'">{{ Number(record.amount) ? money(record.amount) : '' }}</template>
          <template v-else-if="column.key === 'action'">
            <TableActions :actions="[{ key: 'revoke', label: $t('mes.opOutsource.revoke'), icon: UndoOutlined, danger: true, show: revocable, perm: 'mes:opOutsource:move', confirm: $t('mes.opOutsource.revokeConfirm'), onClick: () => revoke(record.id) }]" />
          </template>
        </template>
      </a-table>
      <div class="section-title">{{ $t('mes.wo.tab.attachment') }}</div>
      <AttachmentPanel biz-type="mes_op_outsource" :biz-id="detail.id" :editable="userStore.hasPerm(['mes:opOutsource:add', 'mes:opOutsource:move'])" thumbnails />
    </template>
  </SubPage>
  <OpOutsourceMoveModal ref="moveRef" @success="onChanged" />
  <InstanceDetailDrawer v-model:open="flowOpen" :instance-id="detail?.flowInstanceId" />
</template>

<script setup>
import { computed, ref } from 'vue'
import { PrinterOutlined, UndoOutlined } from '@ant-design/icons-vue'
import { useI18n } from 'vue-i18n'
import AttachmentPanel from '@/components/AttachmentPanel.vue'
import DictTag from '@/components/DictTag.vue'
import SubPage from '@/components/SubPage.vue'
import TableActions from '@/components/common/TableActions.vue'
import { actionColumn } from '@/components/common/tableActions'
import InstanceDetailDrawer from '@/components/workflow/InstanceDetailDrawer.vue'
import { formatQty } from '@/components/wms/wms'
import { closeOpOutsource, getOpOutsource, revokeOpOutsourceLog, submitOpOutsource } from '@/api/mes/opOutsource'
import { useAction } from '@/composables/useAction'
import { useDict } from '@/composables/useDict'
import { OpOutsourceMove, OpOutsourceStatus } from '@/constants/enums'
import { useUserStore } from '@/store/user'
import { money } from '@/utils/number'
import { materialColumns as printMaterialColumns, printDocs } from '@/utils/print'
import { printLabel } from '@/utils/printTemplates'
import OpOutsourceMoveModal from './OpOutsourceMoveModal.vue'

/** 工序委外单详情：明细进度、收发记录、发出 / 收回 / 撤销 / 关闭。通过 ref 调用 open(id) / reload() */
const emit = defineEmits(['edit', 'changed'])
const { t } = useI18n()
const userStore = useUserStore()
useDict('mes_op_outsource_status', 'mes_op_outsource_move')

const open = ref(false)
const detail = ref()
const flowOpen = ref(false)
const moveRef = ref()
async function show(id) {
  detail.value = await getOpOutsource(id)
  open.value = true
}
async function reload() {
  if (open.value && detail.value) detail.value = await getOpOutsource(detail.value.id)
}
function onChanged() {
  reload()
  emit('changed')
}

const submit = useAction(submitOpOutsource, { successKey: (approving) => (approving ? t('mes.opOutsource.submittedApproval') : t('mes.opOutsource.submitted')), reload: onChanged })
const close = useAction(closeOpOutsource, { confirm: () => ({ title: t('mes.opOutsource.closeConfirm'), content: t('mes.opOutsource.closeContent') }), successKey: 'mes.wo.closed', reload: onChanged })
const revoke = useAction(revokeOpOutsourceLog, { successKey: 'mes.opOutsource.revoked', reload: onChanged })
const revocable = computed(() => [OpOutsourceStatus.EXECUTING, OpOutsourceStatus.DONE].includes(detail.value?.status))

const QTY_KEYS = ['qty', 'sentQty', 'atSupplierQty', 'checkingQty', 'goodQty', 'scrapQty', 'returnedQty']
const qtyColumn = (key, title) => ({ title, key, width: 90, align: 'right' })
const itemColumns = [
  { title: t('mes.inspection.wo'), dataIndex: 'woNo', width: 140 },
  { title: t('mes.wo.op'), key: 'op', width: 170 },
  { title: t('mes.wo.product'), key: 'material', width: 200 },
  { title: t('mes.opOutsource.price'), key: 'price', width: 110, align: 'right' },
  qtyColumn('qty', t('mes.opOutsource.qty')),
  qtyColumn('sentQty', t('mes.opOutsource.sentQty')),
  { ...qtyColumn('atSupplierQty', t('mes.opOutsource.atSupplierQty')), width: 110 },
  qtyColumn('checkingQty', t('mes.opOutsource.checkingQty')),
  qtyColumn('goodQty', t('mes.opOutsource.goodQty')),
  qtyColumn('scrapQty', t('mes.opOutsource.scrapQty')),
  { ...qtyColumn('returnedQty', t('mes.opOutsource.returnedQty')), width: 110 }
]
const logColumns = [
  { title: t('mes.opOutsource.moveNo'), dataIndex: 'docNo', width: 150 },
  { title: t('mes.opOutsource.kind'), key: 'kind', width: 80 },
  { title: t('mes.wo.bizDate'), dataIndex: 'bizDate', width: 110 },
  { title: t('mes.opOutsource.woOp'), key: 'op', width: 220 },
  { title: t('common.field.quantity'), key: 'qty', width: 90, align: 'right' },
  { title: t('mes.opOutsource.result'), key: 'result', width: 240 },
  { title: t('mes.opOutsource.payable'), key: 'amount', width: 130, align: 'right' },
  { title: t('qms.trace.inspNo'), dataIndex: 'inspNo', width: 140 },
  { title: t('mes.opOutsource.handler'), dataIndex: 'createByName', width: 100 },
  { title: t('common.field.remark'), dataIndex: 'remark', width: 140, ellipsis: true },
  actionColumn(1, [t('mes.opOutsource.revoke')])
]

/** 名称写中文（打印模板的匹配键），显示时按界面语言翻译（utils/print.js） */
function print() {
  const d = detail.value
  printDocs({
    title: '工序委外单', // i18n-ignore
    no: d.orderNo,
    fields: [
      ['加工商', d.supplierName], // i18n-ignore
      ['委外日期', d.orderDate], // i18n-ignore
      ['要求收回日期', d.dueDate], // i18n-ignore
      ['加工费合计', money(d.totalAmount)] // i18n-ignore
    ],
    columns: [
      ...printMaterialColumns(),
      { title: '生产工单号', key: 'woNo' }, // i18n-ignore
      { title: '工序', value: (r) => `${r.opSeq} ${r.opName}` }, // i18n-ignore
      { title: '数量', value: (r) => formatQty(r.qty), align: 'right' }, // i18n-ignore
      { title: '含税加工单价', value: (r) => formatQty(r.price), align: 'right' }, // i18n-ignore
      { title: '加工费', value: (r) => money(Number(r.qty) * Number(r.price)), align: 'right' } // i18n-ignore
    ],
    rows: d.items,
    note: d.remark,
    signs: [['制单', d.createByName], '经办人', '供应商确认（盖章）'] // i18n-ignore
  }, `${printLabel('工序委外单')} ${d.orderNo}`, 'mes.opOutsource') // i18n-ignore
}

defineExpose({ open: show, reload })
</script>

<style scoped>
.block {
  margin-bottom: 16px;
}
.section-title {
  margin-bottom: 8px;
  font-weight: 600;
}
.danger {
  color: var(--status-critical);
}
</style>
