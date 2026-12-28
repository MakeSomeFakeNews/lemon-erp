<template>
  <a-modal v-model:open="open" :title="$t('qms.ncr.reviewTitle', { no: ncr?.ncrNo || '' })" :confirm-loading="saving" width="760px" @ok="submit">
    <a-alert type="info" show-icon class="block" :message="$t('qms.ncr.reviewTip')" />
    <a-form v-if="ncr" layout="vertical">
      <a-form-item :label="$t('qms.ncr.dispositionLines', { qty: formatQty(ncr.pendingQty), unit: ncr.unit || '' })" required>
        <div v-for="(line, i) in lines" :key="line.key" class="line">
          <div class="line-main">
            <a-select v-model:value="line.disposition" :placeholder="$t('qms.ncr.disposition')" :options="optionsOf(line)" class="line-disposition" @change="(v) => onDisposition(line, v)" />
            <a-input-number v-model:value="line.qty" :min="0" :precision="4" :formatter="trimZeros" :placeholder="$t('common.field.quantity')" class="line-qty" />
            <template v-if="line.disposition === Disposition.REWORK">
              <a-select v-model:value="line.reworkInPlace" :options="reworkOptions" class="line-rework" />
              <WarehouseSelect v-if="!line.reworkInPlace" v-model:value="line.reworkWarehouseId" :placeholder="$t('qms.ncr.reworkWarehouse')" class="line-warehouse" />
            </template>
            <a-button v-if="lines.length > 1" type="text" danger :aria-label="$t('common.action.delete')" @click="lines.splice(i, 1)">
              <template #icon><DeleteOutlined /></template>
            </a-button>
          </div>
          <div v-if="tipOf(line)" class="line-tip">{{ tipOf(line) }}</div>
        </div>
        <div class="line-foot">
          <a-button type="dashed" size="small" :disabled="lines.length >= availableCount" @click="addLine">
            <template #icon><PlusOutlined /></template>{{ $t('qms.ncr.addDisposition') }}
          </a-button>
          <span :class="{ danger: total !== pending }">{{ $t('qms.ncr.dispositionTotal', { total: formatQty(total), qty: formatQty(pending) }) }}</span>
        </div>
      </a-form-item>
      <a-form-item :label="$t('qms.ncr.responsibility')" required>
        <a-radio-group v-model:value="form.responsibility" :options="toOptions(dict.qms_responsibility)" />
      </a-form-item>
      <a-form-item :label="$t('qms.ncr.opinion')">
        <a-textarea v-model:value="form.reviewOpinion" :rows="3" :maxlength="500" />
      </a-form-item>
    </a-form>
  </a-modal>
</template>

<script setup>
import { computed, ref } from 'vue'
import { message } from 'ant-design-vue'
import { DeleteOutlined, PlusOutlined } from '@ant-design/icons-vue'
import { useI18n } from 'vue-i18n'
import WarehouseSelect from '@/components/wms/WarehouseSelect.vue'
import { formatQty } from '@/components/wms/wms'
import { getNcr, reviewNcr } from '@/api/qms'
import { useDict } from '@/composables/useDict'
import { Disposition, QcType, WorkOrderStatus } from '@/constants/enums'
import { toOptions } from '@/utils/dict'

/** 评审处置：按数量拆成多种处置，合计等于待处置数量。通过 ref 调用 open(id)，提交成功触发 success */
const emit = defineEmits(['success'])
const { t } = useI18n()
const dict = useDict('qms_disposition', 'qms_responsibility')

const open = ref(false)
const saving = ref(false)
const ncr = ref()
const lines = ref([])
const form = ref({})
let key = 0

const round4 = (v) => Math.round(v * 10000) / 10000
const trimZeros = (v) => (v === '' || v == null ? '' : String(v).replace(/(\.\d*?)0+$/, '$1').replace(/\.$/, ''))
const pending = computed(() => Number(ncr.value?.pendingQty || 0))
const total = computed(() => round4(lines.value.reduce((s, l) => s + Number(l.qty || 0), 0)))

/** 来料（有供应商、无工单）不能返工；非来料不能退货 */
const incoming = computed(() => !!ncr.value?.supplierId && !!ncr.value?.sourceNo && !ncr.value?.woId)
/** 出货检验不合格：拣出的库存已冻结，可以返工 */
const shipped = computed(() => ncr.value?.inspType === QcType.OQC)
/** 工序委外收回检验不合格：退货为退回加工商重做，不能返工 */
const outsourced = computed(() => !!ncr.value?.outsourceLogId)
const unavailable = (d) => (d === Disposition.REWORK && ((!ncr.value?.woId && !shipped.value) || outsourced.value)) || (d === Disposition.RETURN && !incoming.value && !outsourced.value)
const availableCount = computed(() => dict.qms_disposition.filter((o) => !unavailable(o.value)).length)
const optionsOf = (line) =>
  toOptions(dict.qms_disposition).map((o) => ({ ...o, disabled: unavailable(o.value) || lines.value.some((l) => l !== line && l.disposition === o.value) }))

const woOpen = computed(() => [WorkOrderStatus.RELEASED, WorkOrderStatus.STARTED].includes(ncr.value?.woStatus))
const reworkOptions = computed(() => [
  { value: true, label: t('qms.ncr.reworkInPlace'), disabled: !woOpen.value },
  { value: false, label: t('qms.ncr.reworkByOrder') }
])
/** 检验不合格的产品一般还没有入库，工单未完工时默认在原工单内返工 */
const defaultInPlace = () => woOpen.value && [QcType.FQC, QcType.IPQC, QcType.FAI].includes(ncr.value?.inspType)

const TIPS = {
  RETURN: 'qms.ncr.tips.RETURN',
  SCRAP: 'qms.ncr.tips.SCRAP',
  CONCESSION: 'qms.ncr.tips.CONCESSION',
  SORT: 'qms.ncr.tips.SORT'
}
const OUTSOURCE_TIPS = { RETURN: 'qms.ncr.tips.RETURN_OUTSOURCE', CONCESSION: 'qms.ncr.tips.CONCESSION_OUTSOURCE', SCRAP: 'qms.ncr.tips.SCRAP_OUTSOURCE' }
function tipOf(line) {
  if (!line.disposition) return ''
  if (outsourced.value && OUTSOURCE_TIPS[line.disposition]) return t(OUTSOURCE_TIPS[line.disposition])
  if (line.disposition === Disposition.REWORK) return t(line.reworkInPlace ? 'qms.ncr.tips.REWORK_IN_PLACE' : 'qms.ncr.tips.REWORK')
  if (line.disposition === Disposition.SCRAP && !incoming.value && !shipped.value) return t('qms.ncr.tips.SCRAP_PRODUCT')
  if (line.disposition === Disposition.CONCESSION && !incoming.value && !shipped.value) return t('qms.ncr.tips.CONCESSION_PRODUCT')
  return t(TIPS[line.disposition])
}

const newLine = (l = {}) => ({ key: ++key, disposition: undefined, qty: undefined, reworkInPlace: false, reworkWarehouseId: undefined, ...l })
const addLine = () => lines.value.push(newLine({ qty: Math.max(0, round4(pending.value - total.value)) || undefined }))
function onDisposition(line, v) {
  if (v === Disposition.REWORK) line.reworkInPlace = defaultInPlace()
}

async function show(id) {
  const d = await getNcr(id)
  ncr.value = d
  // 审批拒绝、撤回后重新评审：带出上次的内容；挑选后重新评审的从剩余数量开始
  const last = (d.lines || []).filter((l) => l.executed !== 1)
  lines.value = last.length
    ? last.map((l) => newLine({ disposition: l.disposition, qty: Number(l.qty), reworkInPlace: l.reworkInPlace === 1, reworkWarehouseId: l.reworkWarehouseId || undefined }))
    : [newLine({ qty: Number(d.pendingQty) })]
  form.value = {
    responsibility: d.responsibility || (incoming.value || outsourced.value ? 'SUPPLIER' : undefined),
    reviewOpinion: last.length ? d.reviewOpinion || '' : ''
  }
  open.value = true
}

async function submit() {
  if (!form.value.responsibility || lines.value.some((l) => !l.disposition)) return message.warning(t('qms.ncr.reviewRequired'))
  if (lines.value.some((l) => !(Number(l.qty) > 0))) return message.warning(t('mes.wo.qtyRequired'))
  if (total.value !== pending.value) return message.warning(t('qms.ncr.dispositionTotal', { total: formatQty(total.value), qty: formatQty(pending.value) }))
  if (lines.value.some((l) => l.disposition === Disposition.REWORK && !l.reworkInPlace && !l.reworkWarehouseId)) {
    return message.warning(t('qms.ncr.reworkWarehouseRequired'))
  }
  saving.value = true
  try {
    const approving = await reviewNcr(ncr.value.id, {
      ...form.value,
      lines: lines.value.map(({ disposition, qty, reworkInPlace, reworkWarehouseId }) => ({
        disposition,
        qty,
        reworkInPlace: disposition === Disposition.REWORK && reworkInPlace,
        reworkWarehouseId: disposition === Disposition.REWORK && !reworkInPlace ? reworkWarehouseId : null
      }))
    })
    message.success(approving ? t('qms.ncr.submittedApproval') : t('qms.ncr.executed'))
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
.line {
  margin-bottom: 8px;
}
.line-main {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.line-disposition,
.line-qty {
  width: 130px;
}
.line-rework {
  width: 150px;
}
.line-warehouse {
  flex: 1;
  min-width: 160px;
}
.line-tip {
  margin-top: 2px;
  color: var(--app-text-3);
  font-size: 12px;
}
.line-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.danger {
  color: var(--status-critical);
}
</style>
