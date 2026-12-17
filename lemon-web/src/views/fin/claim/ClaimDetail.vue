<template>
  <!-- 报销单详情：基本信息、明细、附件（票据照片、截图；提交后仍可追加，只能删除本人上传的） -->
  <SubPage :open="open" :title="detail ? $t('fin.claim.detailTitle', { no: detail.claimNo }) : ''" width="min(860px, 100vw)" @close="open = false">
    <template v-if="detail">
      <a-descriptions :column="{ xs: 1, sm: 2 }" size="small" class="block">
        <a-descriptions-item :label="$t('fin.claim.claimant')">{{ detail.userName }}</a-descriptions-item>
        <a-descriptions-item :label="$t('fin.claim.expenseDept')">{{ detail.deptName || '-' }}</a-descriptions-item>
        <a-descriptions-item :label="$t('fin.claim.claimDate')">{{ detail.claimDate }}</a-descriptions-item>
        <a-descriptions-item :label="$t('common.field.status')"><DictTag type="fin_claim_status" :value="detail.status" /></a-descriptions-item>
        <a-descriptions-item :label="$t('common.field.amount')"><b>{{ baseMoney.symbol }}{{ formatMoney(detail.amount) }}</b></a-descriptions-item>
        <a-descriptions-item :label="$t('fin.claim.offsetLoan')">
          {{ detail.loanNo || '-' }}
          <span v-if="Number(detail.loanOffset)" class="sub-text">{{ $t('fin.claim.offsetParen', { amount: formatMoney(detail.loanOffset) }) }}</span>
        </a-descriptions-item>
        <a-descriptions-item :label="$t('fin.claim.pay')">{{ detail.payDate || '-' }} {{ detail.voucherNo || '' }}</a-descriptions-item>
        <a-descriptions-item :label="$t('fin.claim.reason')">{{ detail.remark || '-' }}</a-descriptions-item>
      </a-descriptions>
      <div class="section-title">{{ $t('fin.claim.items') }}</div>
      <a-table row-key="id" size="small" :columns="columns" :data-source="detail.items" :pagination="false">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'account'">{{ record.accountCode }} {{ record.accountName }}</template>
          <template v-else-if="column.key === 'amount'">{{ formatMoney(record.amount) }}</template>
        </template>
      </a-table>
      <div class="section-title attach-title">{{ $t('fin.claim.attachments') }}</div>
      <AttachmentPanel biz-type="fin_claim" :biz-id="detail.id" :editable="userStore.hasPerm(['fin:claim:add', 'fin:claim:pay'])" thumbnails />
    </template>
  </SubPage>
</template>

<script setup>
import { baseMoney } from '@/utils/baseCurrency'
import { ref } from 'vue'
import { useI18n } from 'vue-i18n'
import AttachmentPanel from '@/components/AttachmentPanel.vue'
import DictTag from '@/components/DictTag.vue'
import SubPage from '@/components/SubPage.vue'
import { formatMoney } from '@/components/fin/fin'
import { getClaim } from '@/api/fin'
import { useUserStore } from '@/store/user'

const { t } = useI18n()
const userStore = useUserStore()
const columns = [
  { title: t('fin.claim.expenseDate'), dataIndex: 'expenseDate', width: 120 },
  { title: t('fin.claim.expenseAccount'), key: 'account', width: 200 },
  { title: t('common.field.amount'), key: 'amount', width: 120, align: 'right' },
  { title: t('common.field.description'), dataIndex: 'remark', ellipsis: true }
]
const open = ref(false)
const detail = ref()

async function show(id) {
  detail.value = undefined
  open.value = true
  detail.value = await getClaim(id)
}

defineExpose({ open: show })
</script>

<style scoped>
.sub-text {
  color: var(--app-text-3);
  font-size: 12px;
}
.section-title {
  font-weight: 500;
  margin-bottom: 8px;
}
.attach-title {
  margin-top: 16px;
}
.block {
  margin-bottom: 16px;
}
</style>
