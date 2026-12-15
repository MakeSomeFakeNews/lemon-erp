<template>
  <div class="workspace">
    <a-card v-show="showDept" :bordered="false" class="page-card workspace-side">
      <DeptTree v-model="query.deptId" :tree="deptList" :loading="deptLoading" @change="search" />
    </a-card>

    <div class="table-page workspace-main">
      <a-row :gutter="12" class="stats">
        <a-col v-for="s in statCards" :key="s.label" :xs="12" :md="6">
          <a-card :bordered="false" class="page-card stat-card">
            <div class="stat-label">{{ s.label }}</div>
            <div class="stat-value" :style="{ color: s.color }">{{ s.value }}</div>
          </a-card>
        </a-col>
      </a-row>

      <a-card v-show="showSearch" :bordered="false" class="page-card">
        <SearchForm :model="query" @search="search" @reset="resetQuery">
          <a-form-item :label="$t('hr.employee.employee')" name="keyword">
            <a-input v-model:value="query.keyword" :placeholder="$t('hr.employee.keywordPh')" allow-clear />
          </a-form-item>
          <a-form-item :label="$t('common.field.status')" name="status">
            <a-select v-model:value="query.status" :placeholder="$t('hr.employee.statusPh')" allow-clear :options="toOptions(dict.hr_emp_status)" />
          </a-form-item>
          <a-form-item :label="$t('hr.employee.position')" name="positionId">
            <PositionSelect v-model:value="query.positionId" :placeholder="$t('common.placeholder.all')" />
          </a-form-item>
          <a-form-item :label="$t('hr.employee.empType')" name="empType">
            <a-select v-model:value="query.empType" :placeholder="$t('common.placeholder.all')" allow-clear :options="toOptions(dict.hr_emp_type)" />
          </a-form-item>
        </SearchForm>
      </a-card>

      <a-card :bordered="false" class="page-card table-card">
        <TableToolbar
          :exporter="exportAll" v-model:size="size" v-model:checked="checked" v-model:show-search="showSearch" :columns="columns" @refresh="reload">
          <a-button v-perm="'hr:employee:add'" type="primary" @click="drawer.openCreate({ deptId: query.deptId })">
            <template #icon><PlusOutlined /></template>{{ $t('hr.employee.onboard') }}
          </a-button>
          <a-button v-perm="'hr:employee:add'" @click="importOpen = true">
            <template #icon><ImportOutlined /></template>{{ $t('common.action.import') }}
          </a-button>
          <template #extra>
            <a-tooltip :title="showDept ? $t('hr.employee.hideDept') : $t('hr.employee.showDept')">
              <a-button type="text" @click="showDept = !showDept">
                <template #icon><MenuFoldOutlined v-if="showDept" /><MenuUnfoldOutlined v-else /></template>
              </a-button>
            </a-tooltip>
          </template>
        </TableToolbar>

        <a-table
          row-key="id"
          :size="size"
          :columns="visibleColumns"
          :data-source="list"
          :loading="loading"
          :pagination="pagination"
          :scroll="{ x: scrollX, y: '100%' }"
          @change="onTableChange"
        >
          <template #bodyCell="{ column, record }">
            <template v-if="column.key === 'name'">
              <a @click="openDetail(record)">{{ record.name }}</a>
              <div class="sub-text">{{ record.empNo }} · {{ genderText(record.gender) }}</div>
            </template>
            <template v-else-if="column.key === 'dept'">
              <div>{{ record.deptName || '-' }}</div>
              <div class="sub-text">{{ record.positionName || $t('hr.employee.noPosition') }}</div>
            </template>
            <template v-else-if="column.key === 'empType'">
              <DictTag type="hr_emp_type" :value="record.empType" />
            </template>
            <template v-else-if="column.key === 'status'">
              <DictTag type="hr_emp_status" :value="record.status" />
              <div v-for="p in record.pendingChanges || []" :key="p.id" class="pending">{{ pendingText(p) }}</div>
              <div v-if="record.status === EmployeeStatus.PROBATION && !pendingOf(record, ChangeType.REGULAR)" class="sub-text">{{ $t('hr.employee.regularOn', { date: record.regularDate || '-' }) }}</div>
              <div v-else-if="record.status === EmployeeStatus.LEFT" class="sub-text">{{ $t('hr.employee.leftOn', { date: record.leaveDate }) }}</div>
            </template>
            <template v-else-if="column.key === 'account'">
              <span v-if="record.username">{{ record.username }}</span>
              <span v-else class="sub-text">{{ $t('hr.employee.unlinked') }}</span>
            </template>
            <template v-else-if="column.key === 'action'">
              <TableActions :actions="rowActions(record)" />
            </template>
          </template>
        </a-table>
      </a-card>
    </div>

    <!-- 入职 / 编辑 -->
    <FormDrawer page :drawer="drawer" :create-title="$t('hr.employee.onboard')" :edit-title="$t('hr.employee.editTitle')" width="min(760px, 100vw)">
      <a-form ref="formRef" :model="form" :rules="rules" layout="vertical">
        <a-divider orientation="left" plain>{{ $t('hr.employee.basicInfo') }}</a-divider>
        <a-row :gutter="16">
          <a-col :xs="24" :sm="8">
            <a-form-item :label="$t('hr.employee.empNo')" name="empNo"><a-input v-model:value="form.empNo" :maxlength="32" :placeholder="$t('hr.employee.empNoPh')" /></a-form-item>
          </a-col>
          <a-col :xs="24" :sm="8">
            <a-form-item :label="$t('hr.employee.name')" name="name"><a-input v-model:value="form.name" :maxlength="64" /></a-form-item>
          </a-col>
          <a-col :xs="24" :sm="8">
            <a-form-item :label="$t('hr.employee.gender')" name="gender">
              <a-radio-group v-model:value="form.gender" :options="GENDERS" />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="8">
            <a-form-item :label="$t('hr.employee.birthDate')" name="birthDate">
              <a-date-picker v-model:value="form.birthDate" value-format="YYYY-MM-DD" class="full" />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="16">
            <a-form-item :label="$t('hr.employee.idCard')" name="idCard"><a-input v-model:value="form.idCard" :maxlength="18" /></a-form-item>
          </a-col>
          <a-col :xs="24" :sm="8">
            <a-form-item :label="$t('common.field.phone')" name="phone"><a-input v-model:value="form.phone" :maxlength="32" /></a-form-item>
          </a-col>
          <a-col :xs="24" :sm="8">
            <a-form-item :label="$t('common.field.email')" name="email"><a-input v-model:value="form.email" :maxlength="128" /></a-form-item>
          </a-col>
          <a-col :xs="24" :sm="8">
            <a-form-item :label="$t('hr.employee.education')" name="education">
              <a-select v-model:value="form.education" allow-clear :options="toOptions(dict.hr_education)" />
            </a-form-item>
          </a-col>
        </a-row>
        <a-divider orientation="left" plain>{{ $t('hr.employee.jobInfo') }}</a-divider>
        <a-row :gutter="16">
          <a-col :xs="24" :sm="12">
            <a-form-item :label="$t('common.field.dept')" name="deptId" :extra="isEdit ? $t('hr.employee.deptExtra') : undefined">
              <DeptSelect v-model:value="form.deptId" :disabled="isEdit" />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="12">
            <a-form-item :label="$t('hr.employee.position')" name="positionId">
              <PositionSelect v-model:value="form.positionId" :disabled="isEdit" />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="8">
            <a-form-item :label="$t('hr.employee.empType')" name="empType">
              <a-select v-model:value="form.empType" :options="toOptions(dict.hr_emp_type)" />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="8">
            <a-form-item :label="$t('hr.employee.entryDate')" name="entryDate">
              <a-date-picker v-model:value="form.entryDate" value-format="YYYY-MM-DD" class="full" :disabled="isEdit" />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="8">
            <a-form-item :label="$t('hr.employee.workStartDate')" name="workStartDate" :extra="$t('hr.employee.workStartExtra')">
              <a-date-picker v-model:value="form.workStartDate" value-format="YYYY-MM-DD" class="full" :placeholder="$t('hr.employee.workStartPh')" />
            </a-form-item>
          </a-col>
          <a-col v-if="!isEdit" :xs="24" :sm="8">
            <a-form-item :label="$t('hr.employee.entryStatus')" name="status">
              <a-radio-group v-model:value="form.status">
                <a-radio-button value="PROBATION">{{ $t('hr.employee.probation') }}</a-radio-button>
                <a-radio-button value="REGULAR">{{ $t('hr.employee.directRegular') }}</a-radio-button>
              </a-radio-group>
            </a-form-item>
          </a-col>
          <a-col v-if="form.status === EmployeeStatus.PROBATION" :xs="24" :sm="8">
            <a-form-item :label="$t('hr.employee.regularDate')" name="regularDate"
              :extra="regularScheduled ? $t('hr.employee.regularScheduledExtra') : $t('hr.employee.regularExtra')">
              <a-date-picker v-model:value="form.regularDate" value-format="YYYY-MM-DD" class="full" :disabled="regularScheduled" />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="8">
            <a-form-item :label="$t('hr.employee.shift')" name="shiftId" :extra="$t('hr.employee.shiftExtra')">
              <a-select v-model:value="form.shiftId" allow-clear :options="shiftOptions" />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="8">
            <a-form-item :label="$t('hr.employee.account')" name="userId" :extra="$t('hr.employee.userExtra')">
              <IdentityUserSelect v-model:value="form.userId" :label="form.username" />
            </a-form-item>
          </a-col>
        </a-row>
        <a-divider orientation="left" plain>{{ $t('hr.employee.other') }}</a-divider>
        <a-row :gutter="16">
          <a-col :span="24">
            <a-form-item :label="$t('hr.employee.address')" name="address"><a-input v-model:value="form.address" :maxlength="255" /></a-form-item>
          </a-col>
          <a-col :xs="24" :sm="12">
            <a-form-item :label="$t('hr.employee.emergencyContact')" name="emergencyContact"><a-input v-model:value="form.emergencyContact" :maxlength="64" /></a-form-item>
          </a-col>
          <a-col :xs="24" :sm="12">
            <a-form-item :label="$t('hr.employee.emergencyPhone')" name="emergencyPhone"><a-input v-model:value="form.emergencyPhone" :maxlength="32" /></a-form-item>
          </a-col>
          <a-col :span="24">
            <a-form-item :label="$t('common.field.remark')" name="remark"><a-textarea v-model:value="form.remark" :rows="2" :maxlength="255" /></a-form-item>
          </a-col>
        </a-row>
      </a-form>
    </FormDrawer>

    <!-- 人事异动、修改待生效异动的日期、详情 -->
    <ChangeModal ref="changeRef" @success="reload" />
    <RescheduleModal ref="rescheduleRef" @success="reload" />
    <EmployeeDetail ref="detailRef" @changed="reload" />
    <ImportModal
      v-model:open="importOpen"
      :title="$t('hr.employee.importTitle')"
      :columns="importColumns"
      :importer="importEmployee"
      :sample="{ empNo: 'E0001', name: $t('hr.employee.sampleName'), gender: $t('hr.common.male'), deptId: $t('hr.employee.sampleDept'), entryDate: '2026-01-05' }"
      @success="search"
    />
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { CalendarOutlined, CloseCircleOutlined, ImportOutlined, MenuFoldOutlined, MenuUnfoldOutlined, PlusOutlined, SwapOutlined } from '@ant-design/icons-vue'
import dayjs from 'dayjs'
import DictTag from '@/components/DictTag.vue'
import FormDrawer from '@/components/FormDrawer.vue'
import ImportModal from '@/components/ImportModal.vue'
import SearchForm from '@/components/SearchForm.vue'
import TableToolbar from '@/components/TableToolbar.vue'
import DeptTree from '@/components/tree/DeptTree.vue'
import DeptSelect from '@/components/fin/DeptSelect.vue'
import IdentityUserSelect from '@/components/common/IdentityUserSelect.vue'
import PositionSelect from '@/components/hr/PositionSelect.vue'
import ChangeModal from './ChangeModal.vue'
import EmployeeDetail from './EmployeeDetail.vue'
import RescheduleModal from './RescheduleModal.vue'
import { CHANGE_TYPES, GENDERS, genderText, pendingText } from '@/components/hr/hr'
import {
  addEmployee,
  cancelPendingChange,
  deleteEmployee,
  employeeStats,
  getEmployee,
  importEmployee,
  listShift,
  pageEmployee,
  positionOptions,
  updateEmployee
} from '@/api/hr'
import { deptTree } from '@/api/system/dept'
import { useColumns } from '@/composables/useColumns'
import TableActions from '@/components/common/TableActions.vue'
import { actionColumn } from '@/components/common/tableActions'
import { useDict } from '@/composables/useDict'
import { useFormDrawer } from '@/composables/useFormDrawer'
import { useTable } from '@/composables/useTable'
import { toOptions } from '@/utils/dict'
import { t } from '@/locales'
import { useAction } from '@/composables/useAction'

import { ChangeType, EmployeeStatus } from '@/constants/enums'
const dict = useDict('hr_emp_status', 'hr_emp_type', 'hr_education', 'hr_change_type', 'sys_approve_status', 'hr_contract_type', 'hr_contract_status')
const showDept = ref(true)
const showSearch = ref(true)

const importOpen = ref(false)
/** 部门树展开为 名称 → ID */
const flatMap = (tree, map = new Map()) => {
  ;(tree || []).forEach((d) => {
    map.set(d.name, d.id)
    flatMap(d.children, map)
  })
  return map
}
const importColumns = [
  { title: t('hr.employee.empNo'), key: 'empNo', required: true },
  { title: t('hr.employee.name'), key: 'name', required: true },
  { title: t('hr.employee.gender'), key: 'gender', lookup: async () => new Map([['男', 'M'], ['女', 'F'], ['M', 'M'], ['F', 'F'], [t('hr.common.male'), 'M'], [t('hr.common.female'), 'F']]) }, // i18n-ignore 兼容中文模板
  { title: t('hr.employee.birthDate'), key: 'birthDate', type: 'date' },
  { title: t('hr.employee.idCard'), key: 'idCard' },
  { title: t('common.field.phone'), key: 'phone' },
  { title: t('common.field.email'), key: 'email' },
  { title: t('hr.employee.education'), key: 'education', dict: 'hr_education' },
  { title: t('common.field.dept'), key: 'deptId', required: true, lookup: async () => flatMap(await deptTree()) },
  { title: t('hr.employee.position'), key: 'positionId', lookup: async () => new Map((await positionOptions()).map((p) => [p.name, p.id])) },
  { title: t('hr.employee.empType'), key: 'empType', dict: 'hr_emp_type' },
  { title: t('common.field.status'), key: 'status', dict: 'hr_emp_status' },
  { title: t('hr.employee.entryDate'), key: 'entryDate', type: 'date', required: true },
  { title: t('hr.employee.regularDate'), key: 'regularDate', type: 'date' },
  { title: t('hr.employee.workStartDate'), key: 'workStartDate', type: 'date' },
  { title: t('hr.employee.address'), key: 'address' },
  { title: t('hr.employee.emergencyContact'), key: 'emergencyContact' },
  { title: t('hr.employee.emergencyPhone'), key: 'emergencyPhone' },
  { title: t('common.field.remark'), key: 'remark' }
]

const columns = [
  { title: t('hr.employee.employee'), key: 'name', width: 160, fixed: 'left' },
  { title: t('hr.employee.deptPosition'), key: 'dept', width: 180 },
  { title: t('hr.employee.empType'), key: 'empType', width: 130, dict: 'hr_emp_type' },
  { title: t('common.field.status'), key: 'status', width: 130, dict: 'hr_emp_status' },
  { title: t('hr.employee.entryDate'), dataIndex: 'entryDate', width: 110 },
  { title: t('common.field.phone'), dataIndex: 'phone', width: 130 },
  { title: t('hr.employee.education'), dataIndex: 'education', width: 100, customRender: ({ text }) => dict.hr_education.find((d) => d.value === text)?.label || '-' },
  { title: t('hr.employee.account'), key: 'account', width: 130 },
  actionColumn(3)
]
const { checked, visibleColumns, scrollX } = useColumns(columns, 'hr-employee')

const emptyQuery = () => ({ keyword: undefined, status: undefined, positionId: undefined, empType: undefined, deptId: undefined })
const query = reactive(emptyQuery())
const { list, loading, size, pagination, load, search, onTableChange, exportAll } = useTable(pageEmployee, query)

function resetQuery() {
  Object.assign(query, emptyQuery())
  search()
}

// 部门树
const deptList = ref([])
const deptLoading = ref(false)
async function loadDept() {
  deptLoading.value = true
  try {
    deptList.value = await deptTree()
  } finally {
    deptLoading.value = false
  }
}

// 概况
const stats = ref({})
const statCards = computed(() => [
  { label: t('hr.employee.statActive'), value: stats.value.active ?? '-' },
  { label: t('hr.employee.probation'), value: stats.value.probation ?? '-', color: '#fa8c16' },
  { label: t('hr.employee.statJoined'), value: stats.value.joinedThisMonth ?? '-', color: '#52c41a' },
  { label: t('hr.employee.statLeft'), value: stats.value.leftThisMonth ?? '-', color: '#8c8c8c' }
])
async function loadStats() {
  stats.value = await employeeStats()
}

function reload() {
  load()
  loadStats()
}

const shiftOptions = ref([])
onMounted(async () => {
  load()
  loadDept()
  loadStats()
  const shifts = await listShift().catch(() => [])
  shiftOptions.value = shifts.map((s) => ({ value: s.id, label: t(s.isDefault ? 'hr.employee.shiftOptionDefault' : 'hr.employee.shiftOption', { name: s.name, start: s.startTime, end: s.endTime }) }))
})

// 入职 / 编辑
const FIELDS = ['empNo', 'name', 'gender', 'birthDate', 'idCard', 'phone', 'email', 'education', 'deptId', 'positionId', 'userId',
  'shiftId', 'empType', 'status', 'entryDate', 'regularDate', 'address', 'emergencyContact', 'emergencyPhone', 'remark', 'workStartDate']
const rules = {
  empNo: [
    { required: true, message: t('hr.employee.empNoRequired') },
    { pattern: /^[A-Za-z0-9_-]{1,32}$/, message: t('hr.position.codePattern') }
  ],
  name: [{ required: true, whitespace: true, message: t('hr.employee.nameRequired') }],
  deptId: [{ required: true, message: t('hr.employee.deptRequired') }],
  entryDate: [{ required: true, message: t('hr.employee.entryDateRequired') }],
  idCard: [{ pattern: /^$|^\d{17}[\dXx]$/, message: t('hr.employee.idCardInvalid') }],
  email: [{ type: 'email', message: t('common.rule.email') }]
}
const drawer = useFormDrawer({
  emptyForm: () => ({ id: undefined, ...Object.fromEntries(FIELDS.map((f) => [f, undefined])), gender: 'M', empType: 'FULL_TIME',
    status: EmployeeStatus.PROBATION, entryDate: dayjs().format('YYYY-MM-DD'), username: undefined }),
  fetch: (record) => getEmployee(record.id),
  create: addEmployee,
  update: updateEmployee,
  toPayload: (f) => Object.fromEntries(FIELDS.map((k) => [k, f[k] === '' || f[k] === undefined ? null : f[k]])),
  onSuccess: reload
})
const { formRef, form, isEdit } = drawer
/** 编辑的员工已预约转正：计划转正日期即预约的生效日期，在异动记录中修改 */
const regularScheduled = computed(() => isEdit.value && (form.value.pendingChanges || []).some((p) => p.type === ChangeType.REGULAR))

const remove = useAction(deleteEmployee, { successKey: 'common.msg.deleteSuccess', reload: () => reload() })

// 人事异动：已预约（待生效）的类型不再办理，改为修改生效日期或撤销
const changeRef = ref()
const rescheduleRef = ref()
const detailRef = ref()
const pendingOf = (record, type) => (record.pendingChanges || []).find((p) => p.type === type)
const typeLabel = (type) => CHANGE_TYPES.find((c) => c.value === type)?.label || ''
const changeTypes = (record) => CHANGE_TYPES.filter((c) => (c.value !== ChangeType.REGULAR || record.status === EmployeeStatus.PROBATION)
  && !pendingOf(record, c.value))
const cancelPending = useAction((record, p) => cancelPendingChange(p.id), {
  confirm: (record, p) => t('hr.employee.confirmCancelPending', { name: record.name, date: p.changeDate, type: typeLabel(p.type) }),
  successKey: 'hr.employee.pendingCanceled',
  reload: () => reload()
})

// 行操作：编辑、删除直接显示，人事变动（转正、调岗、离职等）在「更多」中
const rowActions = (record) => [
  { type: 'edit', perm: 'hr:employee:edit', onClick: () => drawer.openEdit(record) },
  { type: 'delete', perm: 'hr:employee:remove', confirm: t('hr.employee.confirmDelete', { name: record.name }), onClick: () => remove(record.id) },
  ...changeTypes(record).map((c) => ({
    key: `change-${c.value}`,
    label: c.label,
    icon: SwapOutlined,
    danger: c.value === ChangeType.LEAVE,
    show: record.status !== EmployeeStatus.LEFT,
    perm: 'hr:employee:change',
    more: true,
    onClick: () => changeRef.value.open(record, c.value)
  })),
  ...(record.pendingChanges || []).flatMap((p) => [
    { key: `reschedule-${p.id}`, label: t('hr.employee.reschedule', { type: typeLabel(p.type) }), icon: CalendarOutlined, perm: 'hr:employee:change',
      more: true, onClick: () => rescheduleRef.value.open(record.name, p) },
    { key: `cancel-${p.id}`, label: t('hr.employee.cancelPending', { type: typeLabel(p.type) }), icon: CloseCircleOutlined, perm: 'hr:employee:change',
      more: true, onClick: () => cancelPending(record, p) }
  ])
]

const openDetail = (record) => detailRef.value.open(record)
</script>

<style scoped>
.stats {
  margin-bottom: 12px;
}
.stat-card :deep(.ant-card-body) {
  padding: 12px 16px;
}
.stat-label {
  color: var(--app-text-3);
  font-size: 12px;
}
.stat-value {
  font-size: 22px;
  font-weight: 600;
}
.sub-text {
  color: var(--app-text-3);
  font-size: 12px;
}
.full {
  width: 100%;
}
.pending {
  color: #fa8c16;
  font-size: 12px;
}
</style>
