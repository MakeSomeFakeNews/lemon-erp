<template>
  <!-- 员工详情：档案、异动记录（待生效的可修改日期或撤销）、劳动合同、培训、附件、变更记录 -->
  <SubPage v-model:open="visible" :title="detail?.name" width="min(760px, 100vw)" destroy-on-close>
    <template v-if="detail">
      <a-descriptions bordered size="small" :column="{ xs: 1, sm: 2 }">
        <a-descriptions-item :label="$t('hr.employee.empNo')">{{ detail.empNo }}</a-descriptions-item>
        <a-descriptions-item :label="$t('common.field.status')">
          <DictTag type="hr_emp_status" :value="detail.status" />
          <div v-for="p in detail.pendingChanges || []" :key="p.id" class="pending">{{ pendingText(p) }}</div>
        </a-descriptions-item>
        <a-descriptions-item :label="$t('common.field.dept')">{{ detail.deptName }}</a-descriptions-item>
        <a-descriptions-item :label="$t('hr.employee.position')">{{ detail.positionName || '-' }}</a-descriptions-item>
        <a-descriptions-item :label="$t('hr.employee.gender')">{{ genderText(detail.gender) }}</a-descriptions-item>
        <a-descriptions-item :label="$t('hr.employee.birthDate')">{{ detail.birthDate || '-' }}</a-descriptions-item>
        <a-descriptions-item :label="$t('hr.employee.idCard')">{{ detail.idCard || '-' }}</a-descriptions-item>
        <a-descriptions-item :label="$t('hr.employee.education')"><DictTag type="hr_education" :value="detail.education" /></a-descriptions-item>
        <a-descriptions-item :label="$t('common.field.phone')">{{ detail.phone || '-' }}</a-descriptions-item>
        <a-descriptions-item :label="$t('common.field.email')">{{ detail.email || '-' }}</a-descriptions-item>
        <a-descriptions-item :label="$t('hr.employee.entryDate')">{{ detail.entryDate }}</a-descriptions-item>
        <a-descriptions-item :label="$t('hr.employee.regularDateActual')">{{ detail.regularDate || '-' }}</a-descriptions-item>
        <a-descriptions-item :label="$t('hr.employee.empType')"><DictTag type="hr_emp_type" :value="detail.empType" /></a-descriptions-item>
        <a-descriptions-item :label="$t('hr.employee.shift')">{{ detail.shiftName || $t('hr.employee.defaultShift') }}</a-descriptions-item>
        <a-descriptions-item :label="$t('hr.employee.account')">{{ detail.username || $t('hr.employee.unlinked') }}</a-descriptions-item>
        <a-descriptions-item :label="$t('hr.employee.emergencyContact')">{{ detail.emergencyContact || '-' }} {{ detail.emergencyPhone }}</a-descriptions-item>
        <a-descriptions-item :label="$t('hr.employee.address')" :span="2">{{ detail.address || '-' }}</a-descriptions-item>
        <a-descriptions-item v-if="detail.leaveDate" :label="$t('hr.employee.left')" :span="2">{{ detail.leaveDate }} {{ detail.leaveReason }}</a-descriptions-item>
      </a-descriptions>
      <a-tabs class="detail-tabs">
        <a-tab-pane key="changes" :tab="$t('hr.employee.changeHistory')">
          <a-timeline>
            <a-timeline-item v-for="c in changes" :key="c.id" :color="timelineColor(c)">
              <div>
                <DictTag type="hr_change_type" :value="c.type" /> {{ c.changeDate }}
                <DictTag v-if="c.status && c.status !== ApproveStatus.DONE" type="sys_approve_status" :value="c.status" />
                <template v-if="c.status === ApproveStatus.PENDING">
                  <a v-perm="'hr:employee:change'" class="op" @click="rescheduleRef.open(detail.name, c)">{{ $t('hr.employee.modifyDate') }}</a>
                  <a v-perm="'hr:employee:change'" class="op danger" @click="cancelPending(c)">{{ $t('hr.employee.revoke') }}</a>
                </template>
              </div>
              <div class="sub-text">{{ changeDesc(c) }}</div>
            </a-timeline-item>
          </a-timeline>
        </a-tab-pane>
        <a-tab-pane key="contract" :tab="$t('hr.employee.contracts')">
          <a-table row-key="id" size="small" :columns="contractColumns" :data-source="contracts" :pagination="false" :scroll="{ x: 640 }">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'contractType'"><DictTag type="hr_contract_type" :value="record.contractType" /></template>
              <template v-else-if="column.key === 'term'">{{ record.startDate }} ~ {{ record.endDate || $t('hr.contract.openEnded') }}</template>
              <template v-else-if="column.key === 'status'">
                <DictTag type="hr_contract_status" :value="record.status" />
                <div v-if="record.status === LaborContractStatus.ACTIVE && record.daysLeft != null && record.daysLeft <= 30" class="warn">
                  {{ record.daysLeft < 0 ? $t('hr.contract.overdueDays', { n: -record.daysLeft }) : record.daysLeft === 0 ? $t('hr.contract.dueToday') : $t('hr.employee.expiresIn', { n: record.daysLeft }) }}
                </div>
                <div v-else-if="record.terminateDate" class="sub-text">{{ record.terminateDate }} {{ record.terminateReason }}</div>
              </template>
            </template>
          </a-table>
          <div v-if="userStore.hasPerm('hr:contract:list')" class="sub-text contract-link">
            <router-link to="/hr/contract">{{ $t('hr.employee.contractLink') }}</router-link>
          </div>
        </a-tab-pane>
        <a-tab-pane key="training" :tab="$t('hr.employee.trainings')">
          <a-table row-key="id" size="small" :columns="trainingColumns" :data-source="trainings" :pagination="false">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'attended'">
                <a-tag :color="record.attended ? 'green' : 'default'" :bordered="false">{{ record.attended ? $t('hr.employee.attended') : $t('hr.employee.absent') }}</a-tag>
              </template>
              <template v-else-if="column.key === 'passed'">
                <span v-if="record.passed === 1" class="ok">{{ $t('hr.employee.passed') }}</span>
                <span v-else-if="record.passed === 0" class="sub-text">{{ $t('hr.employee.failed') }}</span>
                <span v-else class="sub-text">-</span>
              </template>
            </template>
          </a-table>
        </a-tab-pane>
        <a-tab-pane v-if="userStore.hasPerm('hr:employee:attachment')" key="attachment" :tab="$t('hr.employee.attachments')">
          <AttachmentPanel biz-type="hr_employee" :biz-id="detail.id" :editable="userStore.hasPerm('hr:employee:attachmentEdit')" />
        </a-tab-pane>
        <a-tab-pane key="history" :tab="$t('hr.employee.history')">
          <ChangeLogPanel biz-type="hr_employee" :biz-id="detail.id" />
        </a-tab-pane>
      </a-tabs>
    </template>
    <RescheduleModal ref="rescheduleRef" @success="afterPendingChange" />
  </SubPage>
</template>

<script setup>
import { ref } from 'vue'
import SubPage from '@/components/SubPage.vue'
import DictTag from '@/components/DictTag.vue'
import AttachmentPanel from '@/components/AttachmentPanel.vue'
import ChangeLogPanel from '@/components/ChangeLogPanel.vue'
import RescheduleModal from './RescheduleModal.vue'
import { CHANGE_TYPES, genderText, pendingText } from '@/components/hr/hr'
import { cancelPendingChange, employeeChanges, employeeTrainings, getEmployee, pageContract } from '@/api/hr'
import { useAction } from '@/composables/useAction'
import { useUserStore } from '@/store/user'
import { ApproveStatus, ChangeType, LaborContractStatus } from '@/constants/enums'
import { t } from '@/locales'

const emit = defineEmits(['changed'])
const userStore = useUserStore()

const visible = ref(false)
const detail = ref()
const changes = ref([])
const trainings = ref([])
const contracts = ref([])
const rescheduleRef = ref()

const trainingColumns = [
  { title: t('hr.employee.training'), dataIndex: 'trainingTitle' },
  { title: t('common.field.date'), dataIndex: 'startDate', width: 110 },
  { title: t('hr.employee.hours'), dataIndex: 'hours', width: 80 },
  { title: t('hr.employee.attendance'), key: 'attended', width: 110 },
  { title: t('hr.employee.score'), dataIndex: 'score', width: 80 },
  { title: t('hr.employee.result'), key: 'passed', width: 80 }
]
const contractColumns = [
  { title: t('hr.contract.contractNo'), dataIndex: 'contractNo', width: 150 },
  { title: t('common.field.type'), key: 'contractType', width: 130 },
  { title: t('hr.contract.term'), key: 'term', width: 200 },
  { title: t('common.field.status'), key: 'status', width: 150 }
]

async function open(record) {
  visible.value = true
  detail.value = null
  contracts.value = []
  const [d, c, tr, ct] = await Promise.all([
    getEmployee(record.id),
    employeeChanges(record.id),
    employeeTrainings(record.id),
    pageContract({ employeeId: record.id, current: 1, size: 100 }).catch(() => ({ records: [] }))
  ])
  detail.value = d
  changes.value = c
  trainings.value = tr
  contracts.value = ct.records
}

/** 档案和异动记录重新读取（修改、撤销待生效的异动后） */
async function reload() {
  if (!detail.value) return
  const [d, c] = await Promise.all([getEmployee(detail.value.id), employeeChanges(detail.value.id)])
  detail.value = d
  changes.value = c
}

function afterPendingChange() {
  reload()
  emit('changed')
}

const typeLabel = (type) => CHANGE_TYPES.find((c) => c.value === type)?.label || ''
const cancelPending = useAction((c) => cancelPendingChange(c.id), {
  confirm: (c) => t('hr.employee.confirmCancelPending', { name: detail.value.name, date: c.changeDate, type: typeLabel(c.type) }),
  successKey: 'hr.employee.pendingCanceled',
  reload: () => afterPendingChange()
})

function timelineColor(c) {
  if (c.status === ApproveStatus.PENDING) return 'orange'
  return c.type === ChangeType.LEAVE ? 'gray' : c.type === ChangeType.REGULAR ? 'green' : 'blue'
}

function changeDesc(c) {
  switch (c.type) {
    case ChangeType.ENTRY:
      return t('hr.employee.entryDesc', { dept: c.toDeptName || '', position: c.toPositionName || '' })
    case ChangeType.TRANSFER:
      return `${c.fromDeptName || '-'} / ${c.fromPositionName || '-'} → ${c.toDeptName || '-'} / ${c.toPositionName || '-'}`
    case ChangeType.SALARY:
      return t('hr.employee.salaryDesc', { from: c.fromSalary ?? '-', to: c.toSalary ?? '-' })
    default:
      return c.reason || ''
  }
}

defineExpose({ open, reload })
</script>

<style scoped>
.sub-text {
  color: var(--app-text-3);
  font-size: 12px;
}
.detail-tabs {
  margin-top: 16px;
}
.ok {
  color: #52c41a;
}
.warn,
.pending {
  color: #fa8c16;
  font-size: 12px;
}
.contract-link {
  margin-top: 8px;
}
.op {
  margin-left: 8px;
  font-size: 12px;
}
.op.danger {
  color: #ff4d4f;
}
</style>
