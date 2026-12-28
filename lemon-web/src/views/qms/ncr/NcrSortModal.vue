<template>
  <a-modal v-model:open="open" :title="$t('qms.ncr.sortTitle', { no: ncr?.ncrNo || '' })" :confirm-loading="saving" @ok="submit">
    <a-alert type="info" show-icon class="block" :message="$t('qms.ncr.sortTip')" />
    <a-form layout="vertical">
      <a-form-item :label="$t('qms.ncr.sortGood')" required :extra="$t('qms.ncr.sortExtra', { qty: formatQty(sortQty), bad: formatQty(Math.max(0, sortQty - Number(goodQty || 0))) })">
        <a-input-number v-model:value="goodQty" :disabled="selected.length > 0" :min="0" :max="sortQty" class="full" />
      </a-form-item>
      <a-form-item v-if="ncr?.sortSerials?.length" :label="$t('qms.ncr.sortSerials')" :extra="$t('qms.ncr.sortSerialsTip')">
        <a-select v-model:value="selected" mode="multiple" allow-clear :options="serialOptions" @change="onSerialChange" />
      </a-form-item>
    </a-form>
  </a-modal>
</template>

<script setup>
import { computed, ref } from 'vue'
import { message } from 'ant-design-vue'
import { useI18n } from 'vue-i18n'
import { formatQty } from '@/components/wms/wms'
import { getNcr, sortNcr } from '@/api/qms'
import { Disposition } from '@/constants/enums'

/** 录入挑选结果。通过 ref 调用 open(id)，提交成功触发 success */
const emit = defineEmits(['success'])
const { t } = useI18n()

const open = ref(false)
const saving = ref(false)
const ncr = ref()
const goodQty = ref()
const selected = ref([])
const serialOptions = computed(() => (ncr.value?.sortSerials || []).map(value => ({ value, label: value })))

function onSerialChange(values) {
  goodQty.value = values.length || undefined
}

const sortQty = computed(() => Number(ncr.value?.lines?.find((l) => l.disposition === Disposition.SORT && l.executed !== 1)?.qty || 0))

async function show(id) {
  ncr.value = await getNcr(id)
  selected.value = []
  goodQty.value = undefined
  open.value = true
}

async function submit() {
  if (goodQty.value == null) return message.warning(t('qms.ncr.sortGoodRequired'))
  saving.value = true
  try {
    await sortNcr(ncr.value.id, goodQty.value, selected.value.join(',') || undefined)
    message.success(goodQty.value < sortQty.value ? t('qms.ncr.sortedReview') : t('qms.ncr.sorted'))
    open.value = false
    emit('success')
  } finally {
    saving.value = false
  }
}

defineExpose({ open: show })
</script>

<style scoped>
.block {
  margin-bottom: 16px;
}
.full {
  width: 100%;
}
</style>
