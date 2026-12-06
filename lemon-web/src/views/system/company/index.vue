<template>
  <div class="company-page">
    <a-card :bordered="false" class="page-card">
      <template #title>{{ $t('system.company.title') }}</template>
      <template #extra>
        <span class="sub-text">{{ $t('system.company.subtitle') }}</span>
      </template>
      <a-spin :spinning="loading">
        <a-form ref="formRef" :model="form" :rules="rules" layout="vertical" :disabled="!canEdit" class="company-form">
          <div class="section-title">{{ $t('system.company.basic') }}</div>
          <a-row :gutter="16">
            <a-col :xs="24" :md="12">
              <a-form-item :label="$t('system.company.name')" name="name" :extra="$t('system.company.nameHint')">
                <a-input v-model:value="form.name" :maxlength="128" :placeholder="fallbackName || $t('system.company.namePh')" allow-clear />
              </a-form-item>
            </a-col>
            <a-col :xs="24" :md="12">
              <a-form-item :label="$t('system.company.taxNo')" name="taxNo" :extra="$t('system.company.taxNoHint')">
                <a-input v-model:value="form.taxNo" :maxlength="20" allow-clear />
              </a-form-item>
            </a-col>
            <a-col :xs="24" :md="12">
              <a-form-item :label="$t('system.company.legalPerson')" name="legalPerson">
                <a-input v-model:value="form.legalPerson" :maxlength="64" allow-clear />
              </a-form-item>
            </a-col>
            <a-col :xs="24" :md="12">
              <a-form-item :label="$t('system.company.phone')" name="phone">
                <a-input v-model:value="form.phone" :maxlength="64" allow-clear />
              </a-form-item>
            </a-col>
            <a-col :span="24">
              <a-form-item :label="$t('system.company.address')" name="address">
                <a-input v-model:value="form.address" :maxlength="255" allow-clear />
              </a-form-item>
            </a-col>
            <a-col :xs="24" :md="12">
              <a-form-item :label="$t('system.company.bankName')" name="bankName">
                <a-input v-model:value="form.bankName" :maxlength="128" allow-clear />
              </a-form-item>
            </a-col>
            <a-col :xs="24" :md="12">
              <a-form-item :label="$t('system.company.bankAccount')" name="bankAccount">
                <a-input v-model:value="form.bankAccount" :maxlength="64" allow-clear />
              </a-form-item>
            </a-col>
          </a-row>

          <div class="section-title">{{ $t('system.company.taxAccounting') }}</div>
          <a-form-item :label="$t('system.company.taxpayerType')" name="taxpayerType">
            <a-radio-group v-model:value="form.taxpayerType" button-style="solid">
              <a-radio-button v-for="v in Object.values(TaxpayerType)" :key="v" :value="v">{{ $t(`system.company.taxpayer.${v}`) }}</a-radio-button>
            </a-radio-group>
            <div class="sub-text hint">{{ $t(`system.company.taxpayerHint.${form.taxpayerType}`) }}</div>
            <a-alert v-if="form.taxpayerType === TaxpayerType.SMALL && Number(bizRules['scm.defaultTaxRate']) > 3" type="warning" show-icon class="hint"
              :message="$t('system.company.smallRateHint', { rate: bizRules['scm.defaultTaxRate'] })" />
          </a-form-item>
          <a-form-item :label="$t('system.company.accountingStandard')" name="accountingStandard">
            <a-radio-group v-model:value="form.accountingStandard" button-style="solid">
              <a-radio-button v-for="v in Object.values(AccountingStandard)" :key="v" :value="v">{{ $t(`system.company.standard.${v}`) }}</a-radio-button>
            </a-radio-group>
            <div class="sub-text hint">{{ $t('system.company.standardHint') }}</div>
            <a-alert v-if="standardBlocked" type="error" show-icon class="hint" :message="standardBlocked" />
          </a-form-item>
        </a-form>
        <div v-if="canEdit" class="company-actions">
          <a-button :disabled="!dirty" @click="reset">{{ $t('common.action.discard') }}</a-button>
          <a-button type="primary" :loading="saving" :disabled="!dirty || !!standardBlocked" @click="save">{{ $t('common.action.save') }}</a-button>
        </div>
      </a-spin>
    </a-card>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { Modal, message } from 'ant-design-vue'
import { useI18n } from 'vue-i18n'
import { checkStandard, getCompany, saveCompany } from '@/api/system/company'
import { useBizRules } from '@/composables/useBizRules'
import { AccountingStandard, TaxpayerType } from '@/constants/enums'
import { useUserStore } from '@/store/user'

/**
 * 企业信息（每个租户一份）：名称、税号、开票信息供打印抬头、发票等统一读取；纳税人类型影响之后的进项税额处理；
 * 会计制度只能在没有凭证等账务数据时切换，切换时按所选制度重新初始化会计科目表
 */
const { t } = useI18n()
const userStore = useUserStore()
const canEdit = computed(() => userStore.hasPerm('sys:company:edit'))
const { rules: bizRules } = useBizRules({ 'scm.defaultTaxRate': '13' })

const FIELDS = ['name', 'taxNo', 'legalPerson', 'address', 'phone', 'bankName', 'bankAccount', 'taxpayerType', 'accountingStandard']
const formRef = ref()
const form = reactive({ taxpayerType: TaxpayerType.GENERAL, accountingStandard: AccountingStandard.ENTERPRISE })
const saved = ref({})
const fallbackName = ref()
const loading = ref(false)
const saving = ref(false)
/** 不能切换会计制度的原因 */
const standardBlocked = ref()

const rules = {
  taxNo: [{ pattern: /^\s*([0-9A-Za-z]{15,20})?\s*$/, message: t('system.company.taxNoInvalid') }]
}

const norm = (v) => (v == null ? '' : String(v).trim())
const dirty = computed(() => FIELDS.some((f) => norm(form[f]) !== norm(saved.value[f])))

function apply(data) {
  saved.value = { ...data }
  fallbackName.value = data.fallbackName
  FIELDS.forEach((f) => (form[f] = data[f] ?? undefined))
  standardBlocked.value = undefined
}

async function load() {
  loading.value = true
  try {
    apply(await getCompany())
  } finally {
    loading.value = false
  }
}
onMounted(load)

function reset() {
  apply(saved.value)
}

// 选择了不同的会计制度：先检查能否切换（已有凭证等账务数据时不能）
watch(
  () => form.accountingStandard,
  async (v) => {
    standardBlocked.value = undefined
    if (!canEdit.value || !v || v === saved.value.accountingStandard) return
    const r = await checkStandard(v)
    if (form.accountingStandard === v && !r.allowed) standardBlocked.value = r.reason
  }
)

function confirm(content) {
  return new Promise((resolve) => Modal.confirm({ title: t('system.company.confirmTitle'), content, onOk: () => resolve(true), onCancel: () => resolve(false) }))
}

async function save() {
  await formRef.value.validate()
  if (form.accountingStandard !== saved.value.accountingStandard
    && !(await confirm(t('system.company.standardConfirm', { name: t(`system.company.standard.${form.accountingStandard}`) })))) return
  if (form.taxpayerType !== saved.value.taxpayerType
    && !(await confirm(t('system.company.taxpayerConfirm', { name: t(`system.company.taxpayer.${form.taxpayerType}`) })))) return
  saving.value = true
  try {
    const data = await saveCompany(Object.fromEntries(FIELDS.map((f) => [f, form[f] ?? null])))
    apply(data)
    // 打印抬头等使用的企业信息
    userStore.company = { ...data, name: data.name || data.fallbackName }
    message.success(t('common.msg.saved'))
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.company-form,
.company-actions {
  max-width: 880px;
}
.section-title {
  font-weight: 600;
  margin: 4px 0 12px;
}
.hint {
  margin-top: 6px;
}
.company-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}
.sub-text {
  color: var(--app-text-3);
  font-size: 12px;
}
</style>
