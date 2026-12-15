<template>
  <a-alert v-if="items.length" :type="blocked ? 'error' : 'warning'" show-icon class="hold-alert">
    <template #message>{{ $t('scm.docNote.holdTitle') }}</template>
    <template #description>
      <div v-for="h in items" :key="h.id" class="hold-item">
        {{ $t('scm.docNote.holdItem', { doc: docLabel(h), content: h.content }) }}
        <span v-if="h.materialId" class="sub-text"> · {{ materialLabel(h) }}</span>
      </div>
      <div class="sub-text">{{ blocked ? $t('scm.docNote.holdBlock') : $t('scm.docNote.holdWarn') }}</div>
    </template>
  </a-alert>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { Modal } from 'ant-design-vue'
import { useI18n } from 'vue-i18n'
import { holdShipments } from '@/api/scm/docNote'
import { HoldShipmentControl } from '@/constants/enums'
import { docLabel, materialLabel } from './docNote'

/**
 * 销售出库的「暂缓发货」提示：客户或订单有未完成的暂缓发货事项时显示（业务参数 scm.holdShipment.control）。
 * 提示模式下保存前调用 confirm() 再次确认；禁止模式由后端拒绝出库
 */
const props = defineProps({
  customerId: [Number, String],
  orderId: [Number, String]
})
const { t } = useI18n()
const items = ref([])
const control = ref(HoldShipmentControl.WARN)
const blocked = computed(() => control.value === HoldShipmentControl.BLOCK)

let seq = 0
async function load() {
  const current = ++seq
  if (!props.customerId) {
    items.value = []
    return
  }
  const res = await holdShipments(props.customerId, props.orderId || undefined).catch(() => null)
  if (current !== seq) return
  control.value = res?.control || HoldShipmentControl.WARN
  items.value = res?.items || []
}
watch(() => [props.customerId, props.orderId], load, { immediate: true })

/** 提示模式下有暂缓发货事项时弹出确认，返回是否继续出库 */
function confirm() {
  if (!items.value.length || blocked.value) return Promise.resolve(true)
  return new Promise((resolve) => {
    Modal.confirm({
      title: t('scm.docNote.holdConfirm'),
      content: items.value.map((h) => t('scm.docNote.holdItem', { doc: docLabel(h), content: h.content })).join('\n'),
      onOk: () => resolve(true),
      onCancel: () => resolve(false)
    })
  })
}

defineExpose({ confirm, reload: load })
</script>

<style scoped>
.hold-alert {
  margin-bottom: 16px;
}
.hold-item {
  white-space: pre-wrap;
  word-break: break-all;
}
</style>
