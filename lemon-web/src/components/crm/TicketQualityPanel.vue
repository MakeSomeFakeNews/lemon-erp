<template>
  <div class="title">
    {{ $t('crm.ticketQuality.title') }}
    <span v-if="editable" class="title-actions">
      <a-button v-perm="'crm:ticket:handle'" size="small" @click="openNcr">{{ $t('crm.ticketQuality.toNcr') }}</a-button>
      <a-button v-perm="'crm:ticket:handle'" size="small" @click="openCapa">{{ $t('crm.ticketQuality.toCapa') }}</a-button>
    </span>
  </div>
  <a-table v-if="rows.length" row-key="key" size="small" :columns="columns" :data-source="rows" :pagination="false" class="block">
    <template #bodyCell="{ column, record }">
      <template v-if="column.key === 'no'">
        <a v-if="record.link" @click="router.push(record.link)">{{ record.no }}</a>
        <span v-else>{{ record.no }}</span>
      </template>
      <template v-else-if="column.key === 'status'"><DictTag :type="record.statusDict" :value="record.status" /></template>
    </template>
  </a-table>
  <div v-else class="sub-text block">{{ $t('crm.ticketQuality.empty') }}</div>

  <a-modal v-model:open="ncrOpen" :title="$t('crm.ticketQuality.toNcr')" :confirm-loading="saving" width="min(640px, 100vw)" destroy-on-close @ok="submitNcr">
    <a-form layout="vertical">
      <a-row :gutter="16">
        <a-col :span="16">
          <a-form-item :label="$t('crm.common.f.product')" required>
            <MaterialSelect v-model:value="ncr.materialId" :label="ticket.materialCode ? `${ticket.materialCode} ${ticket.materialName}` : undefined" />
          </a-form-item>
        </a-col>
        <a-col :span="8">
          <a-form-item :label="$t('common.field.quantity')" required>
            <a-input-number v-model:value="ncr.qty" :min="0" class="full" />
          </a-form-item>
        </a-col>
        <a-col :span="8">
          <a-form-item :label="$t('crm.ticketQuality.batchNo')"><a-input v-model:value="ncr.batchNo" :maxlength="64" /></a-form-item>
        </a-col>
        <a-col :span="8">
          <a-form-item :label="$t('crm.ticketQuality.woNo')" :extra="$t('crm.ticketQuality.woNoExtra')"><a-input v-model:value="ncr.woNo" :maxlength="32" /></a-form-item>
        </a-col>
        <a-col :span="8">
          <a-form-item :label="$t('crm.ticketQuality.defectType')">
            <a-select v-model:value="ncr.defectType" allow-clear :options="toOptions(dict.mes_defect_type)" />
          </a-form-item>
        </a-col>
      </a-row>
      <a-form-item :label="$t('crm.common.f.description')" required>
        <a-textarea v-model:value="ncr.description" :rows="3" :maxlength="500" show-count />
      </a-form-item>
    </a-form>
  </a-modal>

  <a-modal v-model:open="capaOpen" :title="$t('crm.ticketQuality.toCapa')" :confirm-loading="saving" width="min(640px, 100vw)" destroy-on-close @ok="submitCapa">
    <a-form layout="vertical">
      <a-form-item :label="$t('crm.ticketQuality.capaTitle')" required><a-input v-model:value="capa.title" :maxlength="128" /></a-form-item>
      <a-form-item :label="$t('crm.common.f.description')">
        <a-textarea v-model:value="capa.description" :rows="3" :maxlength="1000" show-count />
      </a-form-item>
      <a-row :gutter="16">
        <a-col :span="12">
          <a-form-item :label="$t('crm.ticketQuality.owner')" required><IdentityUserSelect v-model:value="capa.ownerId" /></a-form-item>
        </a-col>
        <a-col :span="12">
          <a-form-item :label="$t('crm.ticketQuality.dueDate')" required><a-date-picker v-model:value="capa.dueDate" value-format="YYYY-MM-DD" class="full" /></a-form-item>
        </a-col>
      </a-row>
    </a-form>
  </a-modal>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { message } from 'ant-design-vue'
import dayjs from 'dayjs'
import { useI18n } from 'vue-i18n'
import DictTag from '@/components/DictTag.vue'
import IdentityUserSelect from '@/components/common/IdentityUserSelect.vue'
import MaterialSelect from '@/components/wms/MaterialSelect.vue'
import { formatQty } from '@/components/wms/wms'
import { ticketQuality, ticketToCapa, ticketToNcr } from '@/api/crm'
import { useDict } from '@/composables/useDict'
import { useUserStore } from '@/store/user'
import { toOptions } from '@/utils/dict'

/** 服务工单的质量处理：转不合格品处理单、发起纠正预防（8D），显示处理进度。转出后触发 changed */
const props = defineProps({
  ticket: { type: Object, required: true },
  /** 待处理、处理中的工单可以转出 */
  editable: Boolean
})
const emit = defineEmits(['changed'])
const { t } = useI18n()
const router = useRouter()
const userStore = useUserStore()
const dict = useDict('mes_defect_type', 'qms_ncr_status', 'qms_capa_status')

const data = ref({ ncrs: [], capas: [] })
async function load() {
  data.value = await ticketQuality(props.ticket.id)
}
watch(() => props.ticket.id, load, { immediate: true })

const columns = [
  { title: t('crm.ticketQuality.no'), key: 'no', width: 160 },
  { title: t('crm.ticketQuality.content'), dataIndex: 'content', ellipsis: true },
  { title: t('common.field.status'), key: 'status', width: 100 },
  { title: t('crm.ticketQuality.progress'), dataIndex: 'progress', width: 240, ellipsis: true }
]
const linkTo = (perm, path, id) => (userStore.hasPerm(perm) ? { path, query: { id } } : null)
const rows = computed(() => [
  ...data.value.ncrs.map((n) => ({
    key: `n${n.id}`, no: n.ncrNo, content: `${n.materialName} × ${formatQty(n.qty)}`, status: n.status, statusDict: 'qms_ncr_status',
    progress: n.resultNote || '-', link: linkTo('qms:ncr:list', '/qms/ncr', n.id)
  })),
  ...data.value.capas.map((c) => ({
    key: `c${c.id}`, no: c.capaNo, content: c.title, status: c.status, statusDict: 'qms_capa_status',
    progress: t('crm.ticketQuality.capaProgress', { n: c.doneSteps, owner: c.ownerName, due: c.dueDate }), link: linkTo('qms:capa:list', '/qms/capa', c.id)
  }))
])

const saving = ref(false)
async function save(api, payload, opened) {
  saving.value = true
  try {
    await api(props.ticket.id, payload)
    message.success(t('common.msg.operationSuccess'))
    opened.value = false
    load()
    emit('changed')
  } finally {
    saving.value = false
  }
}
const describe = () => [props.ticket.title, props.ticket.description].filter(Boolean).join('：')

const ncrOpen = ref(false)
const ncr = ref({})
function openNcr() {
  ncr.value = { materialId: props.ticket.materialId, qty: 1, batchNo: '', woNo: '', defectType: undefined, description: describe().slice(0, 500) }
  ncrOpen.value = true
}
function submitNcr() {
  const f = ncr.value
  if (!f.materialId || !(Number(f.qty) > 0) || !f.description?.trim()) return message.warning(t('crm.ticketQuality.ncrRequired'))
  return save(ticketToNcr, { ...f, batchNo: f.batchNo || null, woNo: f.woNo || null, defectType: f.defectType || null }, ncrOpen)
}

const capaOpen = ref(false)
const capa = ref({})
function openCapa() {
  capa.value = { title: props.ticket.title, description: (props.ticket.description || '').slice(0, 1000), ownerId: undefined, dueDate: dayjs().add(30, 'day').format('YYYY-MM-DD') }
  capaOpen.value = true
}
function submitCapa() {
  const f = capa.value
  if (!f.title?.trim() || !f.ownerId || !f.dueDate) return message.warning(t('crm.ticketQuality.capaRequired'))
  return save(ticketToCapa, f, capaOpen)
}
</script>

<style scoped>
.title {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
  font-weight: 600;
}
.title-actions {
  display: flex;
  gap: 8px;
}
.block {
  margin-bottom: 16px;
}
.sub-text {
  color: var(--app-text-3);
  font-size: 12px;
}
.full {
  width: 100%;
}
</style>
