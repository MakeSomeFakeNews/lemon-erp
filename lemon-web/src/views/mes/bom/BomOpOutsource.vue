<template>
  <a-checkbox :checked="op.outsource" @change="(e) => toggle(e.target.checked)">{{ $t('mes.opOutsource.outsourced') }}</a-checkbox>
  <a v-if="op.outsource" @click="open = true">{{ $t('mes.opOutsource.setting') }}</a>
  <a-modal v-model:open="open" :title="$t('mes.opOutsource.settingTitle', { name: op.name || op.seq })" :footer="null" destroy-on-close>
    <a-form layout="vertical">
      <a-form-item :label="$t('mes.opOutsource.defaultProcessor')">
        <PartnerSelect v-model:value="op.outsourceSupplierId" type="supplier" :label="op.outsourceSupplierName" allow-clear />
      </a-form-item>
      <a-row :gutter="16">
        <a-col :span="12">
          <a-form-item :label="$t('mes.opOutsource.price')"><a-input-number v-model:value="op.outsourcePrice" :min="0" :precision="4" class="full" /></a-form-item>
        </a-col>
        <a-col :span="12">
          <a-form-item :label="$t('mes.opOutsource.days')" :extra="$t('mes.opOutsource.daysExtra')"><a-input-number v-model:value="op.outsourceDays" :min="0" :precision="0" class="full" /></a-form-item>
        </a-col>
      </a-row>
      <a-checkbox v-model:checked="op.outsourceQc">{{ $t('mes.opOutsource.qcSetting') }}</a-checkbox>
    </a-form>
  </a-modal>
</template>

<script setup>
import { ref } from 'vue'
import PartnerSelect from '@/components/scm/PartnerSelect.vue'

/** 工艺路线中一道工序的委外设置，直接修改传入的工序行 */
const op = defineModel('op', { type: Object, required: true })
const open = ref(false)
function toggle(checked) {
  op.value.outsource = checked
  open.value = checked
}
</script>

<style scoped>
.full {
  width: 100%;
}
</style>
