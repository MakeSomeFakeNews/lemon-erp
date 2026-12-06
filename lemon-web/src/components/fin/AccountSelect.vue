<template>
  <a-select
    :value="value ?? undefined"
    show-search
    :allow-clear="allowClear"
    :placeholder="placeholder"
    :options="options"
    :loading="loading"
    :disabled="disabled"
    option-filter-prop="label"
    :dropdown-match-select-width="400"
    @change="(v) => emit('update:value', v ?? null)"
  />
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { accountOptions, accountPresetCodes, accountScopes, allAccounts } from '@/api/fin'
import { cached } from './fin'
import { t } from '@/locales'

/**
 * 科目选择：默认只能选启用的末级科目（凭证、结算账户、折旧科目）；all 为 true 时可选上级科目（账簿、预算）。
 * prefix：只列出编码以其中之一开头的科目（按企业会计准则的编码书写，如费用科目 ['5101', '6601', '6602']，执行小企业会计准则时由后端换算）；
 * roles：只列出科目范围用途（与后端 AccountRole 一致）下的科目，如 ['CASH', 'BANK'] 限定为现金、银行，科目按「凭证科目设置」
 */
const props = defineProps({
  value: Number,
  all: Boolean,
  prefix: Array,
  roles: Array,
  placeholder: { type: String, default: () => t('fin.accountSelect.placeholder') },
  allowClear: Boolean,
  disabled: Boolean
})
const emit = defineEmits(['update:value'])

const list = ref([])
const scopes = ref(null)
/** prefix 换算为当前会计制度下的编码 */
const presets = ref(null)
const loading = ref(false)
/** 限定的编码前缀：prefix（按会计制度换算）与 roles 对应的科目编码；未加载完时不列出科目 */
const prefixes = computed(() => {
  if (!props.roles && !props.prefix) return undefined
  if ((props.roles && !scopes.value) || (props.prefix && !presets.value)) return []
  const own = (props.prefix || []).map((p) => presets.value[p] || p)
  return [...own, ...(props.roles || []).map((r) => scopes.value[r]).filter(Boolean)]
})
const options = computed(() =>
  list.value
    .filter((a) => !prefixes.value || prefixes.value.some((p) => a.code.startsWith(p)))
    .map((a) => ({ value: a.id, label: `${a.code} ${props.all ? '\u3000'.repeat((a.code.length - 4) / 2) : ''}${a.name}` }))
)

onMounted(async () => {
  loading.value = true
  try {
    const [accounts, codes, preset] = await Promise.all([
      props.all ? cached('accounts-all', allAccounts) : cached('accounts-leaf', accountOptions),
      props.roles ? cached('account-scopes', accountScopes) : null,
      props.prefix?.length ? cached(`account-presets:${props.prefix.join(',')}`, () => accountPresetCodes(props.prefix)) : {}
    ])
    list.value = accounts
    scopes.value = codes
    presets.value = preset
  } finally {
    loading.value = false
  }
})
</script>
