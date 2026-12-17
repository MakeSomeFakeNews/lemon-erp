<template>
  <div class="jxc-assets">
    <div class="page-card header">
      <div class="header-text">
        <div class="sub-text">{{ data.asOf ? $t(data.live ? 'jxc.assets.asOf' : 'jxc.assets.asOfPast', { date: data.asOf }) : '' }}</div>
        <div class="sub-text">{{ $t('jxc.assets.tip') }}</div>
        <a-alert v-if="data.inventoryEstimated" class="estimated" type="warning" show-icon :message="$t('jxc.assets.estimated')" />
        <a-alert v-if="unvouchered.count" class="estimated" type="info" show-icon
                 :message="$t('jxc.assets.unvouchered', { n: unvouchered.count, receipt: money(unvouchered.receipt), payment: money(unvouchered.payment) })" />
      </div>
      <a-space wrap>
        <span class="sub-text">{{ $t('jxc.assets.asOfLabel') }}</span>
        <a-date-picker v-model:value="asOf" value-format="YYYY-MM-DD" :allow-clear="false" :disabled-date="disabledDate"
                       :presets="presets" @change="load" />
        <a-button :loading="loading" @click="load">
          <template #icon><ReloadOutlined /></template>{{ $t('common.action.refresh') }}
        </a-button>
      </a-space>
    </div>

    <a-spin :spinning="loading">
      <a-row :gutter="[16, 16]">
        <a-col v-for="k in kpis" :key="k.key" :xs="12" :md="8" :xl="6" :xxl="3">
          <div class="page-card kpi" :class="{ main: k.main }">
            <div class="sub-text">{{ k.label }}</div>
            <div class="kpi-value" :class="{ neg: k.neg }">{{ baseMoney.symbol }}{{ money(k.value) }}</div>
            <div v-if="k.extra" class="sub-text">{{ k.extra }}</div>
          </div>
        </a-col>
      </a-row>
      <div class="sub-text formula">{{ $t('jxc.assets.netTip') }}</div>

      <a-row :gutter="[16, 16]">
        <a-col :xs="24" :xl="8">
          <a-card :bordered="false" class="page-card" :title="$t('jxc.assets.funds')">
            <a-table row-key="accountId" size="small" :columns="fundColumns" :data-source="data.funds" :pagination="false"
              @change="(p, f, s) => fundSorter.change(s)">
              <template #bodyCell="{ column, record }">
                <template v-if="column.key === 'account'">{{ record.code }} {{ record.name }}</template>
                <template v-else-if="column.key === 'balance'">
                  <span :class="{ neg: Number(record.balance) < 0 }">{{ money(record.balance) }}</span>
                </template>
              </template>
            </a-table>
          </a-card>
        </a-col>
        <a-col :xs="24" :md="12" :xl="8">
          <a-card :bordered="false" class="page-card" :title="$t('jxc.assets.byWarehouse')">
            <EChart :option="pie(data.inventoryByWarehouse, (r) => r.name)" height="260px" />
          </a-card>
        </a-col>
        <a-col :xs="24" :md="12" :xl="8">
          <a-card :bordered="false" class="page-card" :title="$t('jxc.assets.byCategory')">
            <EChart :option="pie(data.inventoryByCategory, (r) => dictLabel(dict.wms_material_category, r.key) || $t('jxc.common.unset'))" height="260px" />
          </a-card>
        </a-col>
        <a-col :xs="24" :xl="12">
          <a-card :bordered="false" class="page-card" :title="$t('jxc.assets.topAr')">
            <a-table row-key="partnerId" size="small" :columns="receivableColumns" :data-source="data.topReceivables" :pagination="false"
              @change="(p, f, s) => receivableSorter.change(s)">
              <template #bodyCell="{ column, record }">
                <template v-if="column.key === 'amount'">{{ money(record.amount) }}</template>
              </template>
            </a-table>
          </a-card>
        </a-col>
        <a-col :xs="24" :xl="12">
          <a-card :bordered="false" class="page-card" :title="$t('jxc.assets.topAp')">
            <a-table row-key="partnerId" size="small" :columns="payableColumns" :data-source="data.topPayables" :pagination="false"
              @change="(p, f, s) => payableSorter.change(s)">
              <template #bodyCell="{ column, record }">
                <template v-if="column.key === 'amount'">{{ money(record.amount) }}</template>
              </template>
            </a-table>
          </a-card>
        </a-col>
      </a-row>
    </a-spin>
  </div>
</template>

<script setup>
import { baseMoney } from '@/utils/baseCurrency'
import { computed, onMounted, ref } from 'vue'
import dayjs from 'dayjs'
import { ReloadOutlined } from '@ant-design/icons-vue'
import EChart from '@/components/charts/EChart.vue'
import { jxcAssets } from '@/api/bi/jxc'
import { shortMoney } from '@/components/charts/charts'
import { dictLabel } from '@/components/bi/jxc/jxc'
import { useDict } from '@/composables/useDict'
import { useTableSort } from '@/composables/useTableSort'
import { money } from '@/utils/number'
import { t } from '@/locales'

const dict = useDict('wms_material_category')
const data = ref({ funds: [], inventoryByWarehouse: [], inventoryByCategory: [], balances: {}, topReceivables: [], topPayables: [] })
const loading = ref(false)
const asOf = ref(dayjs().format('YYYY-MM-DD'))
const disabledDate = (d) => d.isAfter(dayjs(), 'day')
const presets = [
  { label: t('jxc.assets.today'), value: dayjs() },
  { label: t('jxc.assets.lastMonthEnd'), value: dayjs().subtract(1, 'month').endOf('month') },
  { label: t('jxc.assets.lastYearEnd'), value: dayjs().subtract(1, 'year').endOf('year') }
]
const num = (v) => Number(v || 0)

const kpis = computed(() => {
  const d = data.value
  const b = d.balances || {}
  return [
    { key: 'cash', label: t('jxc.assets.cash'), value: d.cashBalance },
    { key: 'bank', label: t('jxc.assets.bank'), value: d.bankBalance },
    { key: 'inventory', label: t('jxc.assets.inventory'), value: d.inventoryAmount },
    { key: 'ar', label: t('jxc.assets.receivable'), value: b.arBalance,
      extra: num(b.arOverdue) ? t('jxc.assets.overdue', { v: money(b.arOverdue) }) : '' },
    { key: 'notesIn', label: t('jxc.assets.notesReceivable'), value: b.notesReceivable, optional: true },
    { key: 'prepaid', label: t('jxc.assets.prepaid'), value: b.advancePaid },
    { key: 'ap', label: t('jxc.assets.payable'), value: b.apBalance },
    { key: 'notesOut', label: t('jxc.assets.notesPayable'), value: b.notesPayable, optional: true },
    { key: 'advance', label: t('jxc.assets.advance'), value: b.advanceReceived },
    { key: 'net', label: t('jxc.assets.netAssets'), value: d.netAssets, main: true, neg: num(d.netAssets) < 0 }
  ].filter((k) => !k.optional || num(k.value) !== 0)
})
const unvouchered = computed(() => data.value.unvouchered || {})

// 资金账户、往来余额排行：列头排序在前端完成（issue #122）
const fundSorter = useTableSort()
const receivableSorter = useTableSort()
const payableSorter = useTableSort()
const fundColumns = computed(() => fundSorter.columns([
  { title: t('jxc.assets.account'), key: 'account', ellipsis: true, sortable: true, sortValue: (r) => r.code },
  { title: t('jxc.assets.balance'), key: 'balance', align: 'right', width: 140, sortable: true }
]))
const partnerColumns = (sorter) => sorter.columns([
  { title: t('jxc.assets.partner'), dataIndex: 'partnerName', ellipsis: true, sortable: true },
  { title: t('jxc.assets.amount'), key: 'amount', align: 'right', width: 160, sortable: true }
])
const receivableColumns = computed(() => partnerColumns(receivableSorter))
const payableColumns = computed(() => partnerColumns(payableSorter))

function pie(list = [], name) {
  return {
    tooltip: { trigger: 'item', valueFormatter: (v) => t('jxc.common.yuan', { v: shortMoney(v) }) },
    legend: { type: 'scroll', bottom: 0 },
    series: [{
      type: 'pie', radius: ['40%', '66%'], center: ['50%', '44%'],
      data: list.filter((r) => num(r.amount) > 0).map((r) => ({ name: name(r), value: num(r.amount) }))
    }]
  }
}

async function load() {
  loading.value = true
  try {
    data.value = await jxcAssets({ asOf: asOf.value })
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.header {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  padding: 12px 16px;
  margin-bottom: 16px;
}
.header-text {
  flex: 1;
  min-width: 280px;
}
.estimated {
  margin-top: 6px;
}
.kpi {
  padding: 14px 16px;
  height: 100%;
}
.kpi.main {
  background: var(--app-primary-bg);
}
.kpi-value {
  font-size: 18px;
  font-weight: 600;
  margin: 4px 0 2px;
}
.formula {
  margin: 8px 0 16px;
}
.neg {
  color: var(--status-critical, #cf1322);
}
.sub-text {
  color: var(--app-text-3);
  font-size: 12px;
}
</style>
