<template>
  <div class="table-page">
    <a-card v-show="showSearch" :bordered="false" class="page-card">
      <SearchForm :model="query" @search="search" @reset="resetQuery">
        <a-form-item :label="$t('crm.common.f.customer')" name="keyword">
          <a-input v-model:value="query.keyword" :placeholder="$t('crm.customer.kwPh')" allow-clear />
        </a-form-item>
        <a-form-item :label="$t('crm.common.f.stage')" name="stage">
          <a-select v-model:value="query.stage" :placeholder="$t('crm.common.all')" allow-clear :options="toOptions(dict.crm_customer_stage)" />
        </a-form-item>
        <a-form-item :label="$t('crm.common.f.industry')" name="industry">
          <a-select v-model:value="query.industry" :placeholder="$t('crm.common.all')" allow-clear :options="toOptions(dict.crm_industry)" />
        </a-form-item>
        <a-form-item :label="$t('crm.common.f.region')" name="region">
          <a-select
            v-model:value="query.region"
            :placeholder="$t('crm.common.all')"
            allow-clear
            show-search
            option-filter-prop="label"
            :options="toOptions(dict.scm_region)"
          />
        </a-form-item>
        <a-form-item v-if="query.scope !== 'pool'" :label="$t('crm.customer.followRemind')" name="dueToday">
          <a-checkbox v-model:checked="query.dueToday">{{ $t('crm.customer.dueToday') }}</a-checkbox>
        </a-form-item>
      </SearchForm>
    </a-card>

    <a-card :bordered="false" class="page-card table-card">
      <TableToolbar
        :exporter="exportAll"
        v-model:size="size"
        v-model:checked="checked"
        v-model:show-search="showSearch"
        :columns="columns"
        @refresh="load"
      >
        <a-radio-group v-model:value="query.scope" button-style="solid" @change="onScope">
          <a-radio-button value="mine">{{ $t('crm.customer.scope.mine') }}</a-radio-button>
          <a-radio-button value="team">{{ $t('crm.customer.scope.team') }}</a-radio-button>
          <a-radio-button value="pool">{{ $t('crm.common.publicPool') }}</a-radio-button>
        </a-radio-group>
        <a-button v-perm="'crm:customer:add'" type="primary" @click="drawer.openCreate()">
          <template #icon><PlusOutlined /></template>{{ $t('crm.customer.add') }}
        </a-button>
        <a-button v-if="query.scope === 'pool'" v-perm="'crm:customer:claim'" :disabled="!selectedKeys.length" @click="claim(selectedKeys)">
          <template #icon><UserAddOutlined /></template>{{ $t('crm.common.claim') }}
        </a-button>
        <a-button v-perm="'crm:customer:assign'" :disabled="!selectedKeys.length" @click="openAssign(selectedKeys)">
          <template #icon><SwapOutlined /></template>{{ $t('crm.common.assign') }}
        </a-button>
        <span v-if="selectedKeys.length" class="selected-tip">
          {{ $t('crm.common.selectedN', { n: selectedKeys.length }) }} <a @click="selectedKeys = []">{{ $t('crm.common.clear') }}</a>
        </span>
      </TableToolbar>

      <a-table
        row-key="customerId"
        :size="size"
        :columns="visibleColumns"
        :data-source="list"
        :loading="loading"
        :pagination="pagination"
        :row-selection="rowSelection"
        :scroll="{ x: scrollX + 32, y: '100%' }"
        @change="onTableChange"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'name'">
            <a @click="openDetail(record)">{{ record.name }}</a>
            <div class="sub-text">
              {{ record.code }} <DictTag type="scm_customer_level" :value="record.level" />
            </div>
          </template>
          <template v-else-if="column.key === 'stage'">
            <DictTag type="crm_customer_stage" :value="record.stage" />
          </template>
          <template v-else-if="column.key === 'industry'">
            <DictTag v-if="record.industry" type="crm_industry" :value="record.industry" />
            <span v-else class="sub-text">-</span>
          </template>
          <template v-else-if="column.key === 'region'">
            <DictTag v-if="record.region" type="scm_region" :value="record.region" />
            <span v-else class="sub-text">-</span>
          </template>
          <template v-else-if="column.key === 'owner'">
            <span v-if="record.ownerName">{{ record.ownerName }}</span>
            <span v-else class="sub-text">{{ $t('crm.common.publicPool') }}</span>
          </template>
          <template v-else-if="column.key === 'contact'">
            <div>{{ record.contact || '-' }}</div>
            <div v-if="record.phone" class="sub-text">{{ record.phone }}</div>
          </template>
          <template v-else-if="column.key === 'opp'">
            <template v-if="record.openOppCount">
              <div>{{ $t('crm.common.countN', { n: record.openOppCount }) }}</div>
              <div class="sub-text">{{ baseMoney.symbol }}{{ formatMoney(record.openOppAmount) }}</div>
            </template>
            <span v-else class="sub-text">-</span>
          </template>
          <template v-else-if="column.key === 'follow'">
            <div>{{ record.lastFollowTime || $t('crm.common.notFollowed') }}</div>
            <div v-if="record.nextFollowTime" :class="isPast(record.nextFollowTime) ? 'danger' : 'sub-text'">
              {{ $t('crm.common.next', { time: record.nextFollowTime }) }}
            </div>
          </template>
          <template v-else-if="column.key === 'action'">
            <TableActions :actions="rowActions(record)" />
          </template>
        </template>
      </a-table>
    </a-card>

    <FormDrawer :drawer="drawer" :create-title="$t('crm.customer.add')" :edit-title="$t('crm.customer.editTitle')">
      <a-alert type="info" show-icon class="tip" :message="drawer.isEdit.value ? $t('crm.customer.editTip') : $t('crm.customer.createTip')" />
      <a-form ref="formRef" :model="form" :rules="rules" layout="vertical">
        <a-divider orientation="left" orientation-margin="0" class="section">{{ $t('crm.customer.section.basic') }}</a-divider>
        <a-row :gutter="16">
          <a-col :xs="24" :sm="12">
            <a-form-item :label="$t('crm.common.f.customerCode')" name="code">
              <a-input v-model:value="form.code" :maxlength="32" :placeholder="$t('crm.customer.codePh')" />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="12">
            <a-form-item :label="$t('crm.customer.name')" name="name">
              <a-input v-model:value="form.name" :maxlength="128" />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="12">
            <a-form-item :label="$t('crm.common.f.customerLevel')" name="level">
              <a-select v-model:value="form.level" allow-clear :options="toOptions(dict.scm_customer_level)" />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="12">
            <a-form-item :label="$t('crm.common.f.contact')" name="contact" :extra="$t('crm.customer.contactTip')">
              <a-input v-model:value="form.contact" :maxlength="64" />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="12">
            <a-form-item :label="$t('crm.customer.contactPhone')" name="phone">
              <a-input v-model:value="form.phone" :maxlength="32" />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="12">
            <a-form-item :label="$t('crm.common.f.region')" name="region">
              <a-select
                v-model:value="form.region"
                allow-clear
                show-search
                option-filter-prop="label"
                :placeholder="$t('crm.customer.regionPh')"
                :options="optionsWithCurrent(dict.scm_region, form.region)"
              />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="12">
            <a-form-item :label="$t('crm.common.f.taxNo')" name="taxNo">
              <a-input v-model:value="form.taxNo" :maxlength="32" />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="12">
            <a-form-item :label="$t('crm.common.f.website')" name="website">
              <a-input v-model:value="form.website" :maxlength="128" />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="12">
            <a-form-item :label="$t('crm.common.f.address')" name="address">
              <a-input v-model:value="form.address" :maxlength="255" />
            </a-form-item>
          </a-col>
        </a-row>
        <a-divider orientation="left" orientation-margin="0" class="section">{{ $t('crm.customer.section.biz') }}</a-divider>
        <a-row :gutter="16">
          <a-col :xs="24" :sm="12">
            <a-form-item :label="$t('crm.customer.stage')" name="stage">
              <a-select v-model:value="form.stage" :options="toOptions(dict.crm_customer_stage)" />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="12">
            <a-form-item :label="$t('crm.common.f.industry')" name="industry">
              <a-select v-model:value="form.industry" allow-clear :options="toOptions(dict.crm_industry)" />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="12">
            <a-form-item :label="$t('crm.common.f.source')" name="source">
              <a-select v-model:value="form.source" allow-clear :options="toOptions(dict.crm_source)" />
            </a-form-item>
          </a-col>
        </a-row>
      </a-form>
    </FormDrawer>

    <a-modal v-model:open="assignOpen" :title="$t('crm.customer.assignTitle')" :confirm-loading="assigning" destroy-on-close @ok="submitAssign">
      <p>{{ $t('crm.customer.assignTo', { n: assignIds.length }) }}</p>
      <IdentityUserSelect v-model:value="assignOwner" :placeholder="$t('crm.customer.assignPh')" class="full" />
      <div class="sub-text hint">{{ $t('crm.customer.assignHint') }}</div>
    </a-modal>

    <CustomerDetail v-model:open="detailOpen" :customer-id="detailId" @changed="load" />
    <FollowupModal v-model:open="followOpen" target-type="CUSTOMER" :target-id="followId" :title="followTitle" @success="load" />
  </div>
</template>

<script setup>
import { baseMoney } from '@/utils/baseCurrency'
import { onMounted, reactive, ref } from 'vue'
import { useRoute } from 'vue-router'
import { message } from 'ant-design-vue'
import { useI18n } from 'vue-i18n'
import { MessageOutlined, PlusOutlined, RollbackOutlined, SwapOutlined, UserAddOutlined } from '@ant-design/icons-vue'
import TableActions from '@/components/common/TableActions.vue'
import { actionColumn } from '@/components/common/tableActions'
import DictTag from '@/components/DictTag.vue'
import FormDrawer from '@/components/FormDrawer.vue'
import SearchForm from '@/components/SearchForm.vue'
import TableToolbar from '@/components/TableToolbar.vue'
import IdentityUserSelect from '@/components/common/IdentityUserSelect.vue'
import CustomerDetail from '@/components/crm/CustomerDetail.vue'
import FollowupModal from '@/components/crm/FollowupModal.vue'
import { addCrmCustomer, assignCustomers, claimCustomers, getCrmCustomer, pageCrmCustomer, releaseCustomers, updateCrmCustomer } from '@/api/crm'
import { useColumns } from '@/composables/useColumns'
import { useDict } from '@/composables/useDict'
import { useFormDrawer } from '@/composables/useFormDrawer'
import { useTable } from '@/composables/useTable'
import { useUserStore } from '@/store/user'
import { optionsWithCurrent, toOptions } from '@/utils/dict'
import { formatMoney } from '@/components/scm/scm'
import { isPast } from '@/components/crm/crm'

const route = useRoute()
const userStore = useUserStore()
const { t } = useI18n()
const dict = useDict('scm_customer_level', 'crm_customer_stage', 'crm_industry', 'crm_source', 'scm_region')

const columns = [
  { title: t('crm.common.f.customer'), key: 'name', width: 240 },
  { title: t('crm.common.f.stage'), key: 'stage', width: 110, dict: 'crm_customer_stage' },
  { title: t('crm.common.f.industry'), key: 'industry', width: 110, dict: 'crm_industry' },
  { title: t('crm.common.f.owner'), key: 'owner', width: 110 },
  { title: t('crm.common.f.contact'), key: 'contact', width: 150 },
  { title: t('crm.customer.col.openOpp'), key: 'opp', width: 150, align: 'right' },
  { title: t('crm.common.f.region'), key: 'region', width: 110, dict: 'scm_region' },
  { title: t('crm.customer.col.follow'), key: 'follow', width: 220 },
  // 公海：详情、领取、分配；我的客户：详情、写跟进、编辑、更多（分配 / 转移、退回公海）
  actionColumn(4, [t('common.action.detail')])
]
const { checked, visibleColumns, scrollX } = useColumns(columns, 'crm-customer')
const showSearch = ref(true)

const emptyQuery = () => ({ keyword: undefined, stage: undefined, industry: undefined, region: undefined, dueToday: false })
const query = reactive({ scope: 'mine', ...emptyQuery() })
const { list, loading, size, pagination, selectedKeys, rowSelection, load, search, onTableChange, exportAll } = useTable(pageCrmCustomer, query, {
  params: (q) => ({ ...q, dueToday: q.scope !== 'pool' && q.dueToday ? true : undefined })
})

function resetQuery() {
  Object.assign(query, emptyQuery())
  search()
}

function onScope() {
  selectedKeys.value = []
  search()
}

onMounted(() => {
  if (route.query.scope) query.scope = route.query.scope
  load()
  if (route.query.customerId) openDetail({ customerId: Number(route.query.customerId) })
})

const isOwner = (r) => r.ownerId && r.ownerId === userStore.user?.id

function rowActions(record) {
  const pool = query.scope === 'pool'
  return [
    { type: 'detail', onClick: () => openDetail(record) },
    { key: 'claim', label: t('crm.common.claim'), icon: UserAddOutlined, show: pool, perm: 'crm:customer:claim', onClick: () => claim([record.customerId]) },
    { key: 'follow', label: t('crm.common.writeFollowup'), icon: MessageOutlined, show: !pool, perm: 'crm:followup:add', onClick: () => openFollow(record) },
    { type: 'edit', show: !pool && (isOwner(record) || userStore.hasPerm('crm:customer:edit')), onClick: () => drawer.openEdit(record) },
    {
      key: 'assign',
      label: pool ? t('crm.common.assign') : t('crm.customer.assignTransfer'),
      icon: SwapOutlined,
      perm: 'crm:customer:assign',
      more: true,
      onClick: () => openAssign([record.customerId])
    },
    {
      key: 'release',
      label: t('crm.customer.release'),
      icon: RollbackOutlined,
      show: !pool && (isOwner(record) || userStore.hasPerm('crm:customer:assign')),
      more: true,
      onClick: () => release(record)
    }
  ]
}

// ---------------------------------------------------------------- 新增 / 编辑

const rules = {
  code: [
    { required: true, message: t('crm.customer.codeRequired') },
    { pattern: /^[A-Za-z0-9_-]{1,32}$/, message: t('crm.common.codePattern') }
  ],
  name: [{ required: true, whitespace: true, message: t('crm.customer.nameRequired') }]
}
// 编码到网站是客户资料（与往来单位共用），阶段、行业、来源是 CRM 的经营信息
const FIELDS = ['code', 'name', 'level', 'contact', 'phone', 'region', 'taxNo', 'website', 'address', 'stage', 'industry', 'source']
const drawer = useFormDrawer({
  emptyForm: () => ({ id: undefined, ...Object.fromEntries(FIELDS.map((f) => [f, undefined])), stage: 'POTENTIAL' }),
  fetch: async (record) => {
    const d = await getCrmCustomer(record.customerId)
    return { ...Object.fromEntries(FIELDS.map((f) => [f, d[f] ?? undefined])), id: d.customerId }
  },
  create: addCrmCustomer,
  update: updateCrmCustomer,
  toPayload: (f) => Object.fromEntries(FIELDS.map((k) => [k, f[k] === '' || f[k] === undefined ? null : f[k]])),
  onSuccess: load
})
const { formRef, form } = drawer

// ---------------------------------------------------------------- 分配、领取、放回公海

const assignOpen = ref(false)
const assignIds = ref([])
const assignOwner = ref(null)
const assigning = ref(false)

function openAssign(ids) {
  assignIds.value = [...ids]
  assignOwner.value = null
  assignOpen.value = true
}

async function submitAssign() {
  assigning.value = true
  try {
    await assignCustomers(assignIds.value, assignOwner.value)
    message.success(assignOwner.value ? t('crm.customer.assigned') : t('crm.customer.released'))
    assignOpen.value = false
    selectedKeys.value = []
    load()
  } finally {
    assigning.value = false
  }
}

async function claim(ids) {
  const count = await claimCustomers(ids)
  if (count === ids.length) message.success(t('crm.customer.claimed', { n: count }))
  else message.warning(t('crm.customer.claimPartial', { n: count, m: ids.length - count }))
  selectedKeys.value = []
  load()
}

async function release(record) {
  await releaseCustomers([record.customerId])
  message.success(t('crm.customer.releasedOne', { name: record.name }))
  load()
}

// ---------------------------------------------------------------- 详情、跟进

const detailOpen = ref(false)
const detailId = ref()
function openDetail(record) {
  detailId.value = record.customerId
  detailOpen.value = true
}

const followOpen = ref(false)
const followId = ref()
const followTitle = ref('')
function openFollow(record) {
  followId.value = record.customerId
  followTitle.value = t('crm.common.followTitle', { name: record.name })
  followOpen.value = true
}
</script>

<style scoped>
.sub-text {
  color: var(--app-text-3);
  font-size: 12px;
}
.danger {
  color: #f5222d;
  font-size: 12px;
}
.full {
  width: 100%;
}
.tip {
  margin-bottom: 16px;
}
.section {
  margin-top: 0;
  font-size: 14px;
}
.hint {
  margin-top: 8px;
}
</style>
