<template>
  <a-modal v-model:open="visible" :title="form ? $t('mes.eqCheck.formTitle', { name: `${form.code} ${form.name}` }) : ''" width="min(820px, 100vw)" :confirm-loading="saving" :ok-text="$t('mes.eqCheck.submit')" @ok="submit">
    <template v-if="form">
      <div class="head">
        <a-button size="small" @click="allNormal">{{ $t('mes.eqCheck.allNormal') }}</a-button>
      </div>
      <a-table row-key="id" size="small" :columns="columns" :data-source="form.items" :pagination="false" :scroll="{ y: 420 }">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'name'">
            <div>{{ record.seq }}. {{ record.name }}</div>
            <div class="sub-text">{{ standardText(record) }}</div>
          </template>
          <template v-else-if="column.key === 'value'">
            <a-input-number v-if="record.method === CheckMethod.NUMBER" v-model:value="values[record.id].value" :addon-after="record.unit || undefined" :status="isAbnormal(record) ? 'error' : undefined" class="full" />
            <a-radio-group v-else v-model:value="values[record.id].abnormal" button-style="solid" size="small">
              <a-radio-button :value="false">{{ $t('mes.eqCheck.normal') }}</a-radio-button>
              <a-radio-button :value="true">{{ $t('mes.eqCheck.abnormal') }}</a-radio-button>
            </a-radio-group>
          </template>
          <a-input v-else-if="column.key === 'remark'" v-model:value="values[record.id].remark" :maxlength="255" :placeholder="isAbnormal(record) ? $t('mes.eqCheck.abnormalPh') : ''" />
        </template>
      </a-table>
      <a-checkbox v-if="abnormalCount" v-model:checked="repair" class="repair">{{ $t('mes.eqCheck.repair', { n: abnormalCount }) }}</a-checkbox>
      <a-input v-model:value="remark" :maxlength="255" :placeholder="$t('common.field.remark')" class="remark" />
    </template>
  </a-modal>
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import { message } from 'ant-design-vue'
import { useI18n } from 'vue-i18n'
import { checkForm, submitCheck } from '@/api/mes/equipmentCheck'
import { CheckMethod } from '@/constants/enums'
import { abnormalOf, standardText as standardOf } from './check'

/** 点检录入：open(设备 ID)，逐项填写后提交，有异常时默认报修 */
const emit = defineEmits(['success'])
const { t } = useI18n()
const visible = ref(false)
const saving = ref(false)
const form = ref()
const values = reactive({})
const remark = ref('')
const repair = ref(true)
const columns = [
  { title: t('mes.eqCheck.item'), key: 'name' },
  { title: t('mes.eqCheck.result'), key: 'value', width: 200 },
  { title: t('mes.eqCheck.note'), key: 'remark', width: 220 }
]
const standardText = (i) => standardOf(i, t)
const isAbnormal = (i) => abnormalOf(i, values[i.id])
const filled = (i) => (i.method === CheckMethod.NUMBER ? values[i.id].value != null : values[i.id].abnormal != null)
const abnormalCount = computed(() => (form.value?.items || []).filter(isAbnormal).length)

async function open(equipmentId) {
  form.value = await checkForm({ equipmentId })
  Object.keys(values).forEach((k) => delete values[k])
  form.value.items.forEach((i) => (values[i.id] = { abnormal: undefined, value: undefined, remark: '' }))
  remark.value = ''
  repair.value = true
  visible.value = true
}
/** 还没有判断的项目全部填正常，数值仍须逐个填写 */
function allNormal() {
  form.value.items.filter((i) => i.method === CheckMethod.JUDGE && values[i.id].abnormal == null).forEach((i) => (values[i.id].abnormal = false))
}
async function submit() {
  const missing = form.value.items.find((i) => !filled(i))
  if (missing) return message.warning(t('mes.eqCheck.fillItem', { name: missing.name }))
  saving.value = true
  try {
    await submitCheck({
      equipmentId: form.value.equipmentId, remark: remark.value || null, repair: abnormalCount.value > 0 && repair.value,
      items: form.value.items.map((i) => ({ itemId: i.id, abnormal: values[i.id].abnormal ?? null, value: values[i.id].value ?? null, remark: values[i.id].remark || null }))
    })
    message.success(t('mes.eqCheck.submitted'))
    visible.value = false
    emit('success')
  } finally {
    saving.value = false
  }
}
defineExpose({ open })
</script>

<style scoped>
.head {
  margin-bottom: 8px;
}
.full {
  width: 100%;
}
.repair {
  margin-top: 12px;
}
.remark {
  margin-top: 12px;
}
.sub-text {
  color: var(--app-text-3);
  font-size: 12px;
}
</style>
