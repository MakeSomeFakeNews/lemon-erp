<template>
  <div class="table-page">
    <a-card :bordered="false" class="page-card table-card">
      <TableToolbar v-model:size="size" v-model:checked="checked" :columns="columns" @refresh="load">
        <a-select v-model:value="query.status" :placeholder="$t('mes.doc.allStatus')" allow-clear :options="toOptions(dict.qms_ncr_status)" class="filter" @change="search" />
        <a-input-search v-model:value="query.keyword" :placeholder="$t('qms.ncr.keywordPh')" allow-clear class="filter-wide" @search="search" />
        <template #extra>
          <a-button v-perm="'qms:ncr:add'" type="primary" @click="drawer.openCreate()">
            <template #icon><PlusOutlined /></template>{{ $t('qms.ncr.add') }}
          </a-button>
        </template>
      </TableToolbar>

      <a-table
        row-key="id"
        :size="size"
        :columns="visibleColumns"
        :data-source="list"
        :loading="loading"
        :pagination="pagination"
        :scroll="{ x: scrollX, y: '100%' }"
        @change="onTableChange"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'ncrNo'">
            <a @click="openDetail(record.id)">{{ record.ncrNo }}</a>
            <div class="sub-text"><DictTag type="qms_ncr_source" :value="record.source" /></div>
          </template>
          <template v-else-if="column.key === 'source'">
            <div>{{ record.sourceNo || record.ticketNo || '-' }}</div>
            <div class="sub-text">{{ record.supplierName || (record.woNo ? $t('mes.wo.detailTitle', { no: record.woNo }) : '') }}</div>
          </template>
          <template v-else-if="column.key === 'material'">
            <div>{{ record.materialCode }} {{ record.materialName }}</div>
            <div class="sub-text">{{ formatQty(record.qty) }} {{ record.unit }}{{ record.batchNo ? ' · ' + $t('mes.inspection.batchNo', { no: record.batchNo }) : '' }}</div>
          </template>
          <template v-else-if="column.key === 'description'">
            <DictTag v-if="record.defectType" type="mes_defect_type" :value="record.defectType" />
            <span class="desc">{{ record.description }}</span>
          </template>
          <template v-else-if="column.key === 'disposition'">
            <template v-if="record.disposition">
              <span v-for="d in dispositionsOf(record)" :key="d"><DictTag type="qms_disposition" :value="d" /></span>
              <div class="sub-text"><DictTag type="qms_responsibility" :value="record.responsibility" /></div>
            </template>
            <span v-else class="sub-text">{{ $t('qms.ncr.pendingReview') }}</span>
          </template>
          <template v-else-if="column.key === 'status'"><DictTag type="qms_ncr_status" :value="record.status" /></template>
          <template v-else-if="column.key === 'action'">
            <TableActions
              :actions="[
                { type: 'view', onClick: () => openDetail(record.id) },
                { type: 'audit', label: $t('qms.ncr.review'), show: record.status === NcrStatus.OPEN, perm: 'qms:ncr:edit', onClick: () => reviewRef.open(record.id) },
                { type: 'confirm', key: 'sort', label: $t('qms.ncr.sortResult'), show: record.status === NcrStatus.SORTING, perm: 'qms:ncr:edit', onClick: () => sortRef.open(record.id) }
              ]"
            />
          </template>
        </template>
      </a-table>
    </a-card>

    <!-- 手工登记 -->
    <FormDrawer :drawer="drawer" :create-title="$t('qms.ncr.addTitle')" :edit-title="$t('qms.ncr.addTitle')">
      <a-form ref="formRef" :model="form" :rules="rules" layout="vertical">
        <a-form-item :label="$t('qms.capa.source')" name="source">
          <a-radio-group v-model:value="form.source" :options="sourceOptions" />
        </a-form-item>
        <a-row :gutter="16">
          <a-col :span="16">
            <a-form-item :label="$t('mes.wo.material')" name="materialId">
              <MaterialSelect v-model:value="form.materialId" />
            </a-form-item>
          </a-col>
          <a-col :span="8">
            <a-form-item :label="$t('common.field.quantity')" name="qty">
              <a-input-number v-model:value="form.qty" :min="0" class="full" />
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item :label="$t('mes.inspection.woNo')" name="woNo" :extra="$t('qms.ncr.woExtra')">
              <a-input v-model:value="form.woNo" :maxlength="32" />
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item :label="$t('mes.woDocForm.batchNo')" name="batchNo">
              <a-input v-model:value="form.batchNo" :maxlength="64" />
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item :label="$t('mes.mrp.supplier')" name="supplierId" :extra="$t('qms.ncr.supplierExtra')">
              <PartnerSelect v-model:value="form.supplierId" type="supplier" allow-clear />
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item :label="$t('qms.ncr.defectType')" name="defectType">
              <a-select v-model:value="form.defectType" allow-clear :options="toOptions(dict.mes_defect_type)" />
            </a-form-item>
          </a-col>
        </a-row>
        <a-form-item :label="$t('qms.ncr.description')" name="description">
          <a-textarea v-model:value="form.description" :rows="3" :maxlength="500" show-count />
        </a-form-item>
        <a-form-item :label="$t('mes.wo.tab.attachment')">
          <AttachmentPanel ref="attachRef" biz-type="qms_ncr" editable deferred thumbnails />
        </a-form-item>
      </a-form>
    </FormDrawer>

    <NcrReviewModal ref="reviewRef" @success="onHandled" />
    <NcrSortModal ref="sortRef" @success="onHandled" />

    <!-- 详情 -->
    <SubPage :open="detailOpen" :title="detail ? $t('qms.ncr.detailTitle', { no: detail.ncrNo }) : ''" width="min(900px, 100vw)" @close="detailOpen = false">
      <template v-if="detail" #extra>
        <a-space>
          <a-button v-if="detail.flowInstanceId" @click="flowOpen = true">{{ $t('mes.ecn.flowRecord') }}</a-button>
          <a-button v-if="detail.status === NcrStatus.DONE" v-perm="'qms:capa:add'" @click="router.push({ path: '/qms/capa', query: { ncrId: detail.id } })">{{ $t('qms.ncr.start8d') }}</a-button>
          <a-button v-if="detail.status === NcrStatus.DONE && detail.supplierId" v-perm="'qms:claim:add'" @click="router.push({ path: '/qms/claim', query: { ncrId: detail.id } })">
            {{ $t('qms.ncr.claim') }}
          </a-button>
          <template v-if="detail.status === NcrStatus.OPEN">
            <a-button v-perm="'qms:ncr:edit'" type="primary" @click="reviewRef.open(detail.id)">{{ $t('qms.ncr.review') }}</a-button>
            <span v-if="!partlyExecuted" v-perm="'qms:ncr:edit'">
              <a-popconfirm v-if="detail.source === NcrSource.INSPECTION && !detail.outsourceLogId" :title="$t('qms.ncr.cancelConfirm')" @confirm="cancel">
                <a-button>{{ $t('common.action.cancel') }}</a-button>
              </a-popconfirm>
            </span>
          </template>
          <a-button v-if="detail.status === NcrStatus.SORTING" v-perm="'qms:ncr:edit'" type="primary" @click="sortRef.open(detail.id)">{{ $t('qms.ncr.sortResult') }}</a-button>
          <span v-if="!partlyExecuted && detail.source !== NcrSource.INSPECTION && [NcrStatus.OPEN, NcrStatus.CANCELLED].includes(detail.status)" v-perm="'qms:ncr:remove'">
            <a-popconfirm :title="$t('qms.ncr.deleteConfirm')" @confirm="remove">
              <a-button danger>{{ $t('common.action.delete') }}</a-button>
            </a-popconfirm>
          </span>
        </a-space>
      </template>
      <template v-if="detail">
        <a-descriptions :column="{ xs: 1, sm: 2 }" size="small" bordered class="block">
          <a-descriptions-item :label="$t('qms.capa.source')"><DictTag type="qms_ncr_source" :value="detail.source" /> {{ detail.inspNo ? $t('mes.inspection.detailTitle', { no: detail.inspNo }) : '' }}</a-descriptions-item>
          <a-descriptions-item :label="$t('common.field.status')"><DictTag type="qms_ncr_status" :value="detail.status" /></a-descriptions-item>
          <a-descriptions-item :label="$t('mes.wo.material')">{{ detail.materialCode }} {{ detail.materialName }} {{ detail.spec || '' }}</a-descriptions-item>
          <a-descriptions-item :label="$t('common.field.quantity')">{{ formatQty(detail.qty) }} {{ detail.unit }}{{ detail.batchNo ? ' · ' + $t('mes.inspection.batchNo', { no: detail.batchNo }) : '' }}</a-descriptions-item>
          <a-descriptions-item :label="$t('qms.ncr.sourceDoc')">{{ detail.sourceNo || '-' }}</a-descriptions-item>
          <a-descriptions-item :label="$t('qms.ncr.supplierWo')">{{ detail.supplierName || detail.woNo || '-' }}</a-descriptions-item>
          <a-descriptions-item v-if="detail.ticketNo" :label="$t('qms.ncr.ticket')" :span="2">{{ detail.ticketNo }}</a-descriptions-item>
          <a-descriptions-item :label="$t('qms.ncr.description')" :span="2">
            <DictTag v-if="detail.defectType" type="mes_defect_type" :value="detail.defectType" /> {{ detail.description }}
          </a-descriptions-item>
          <a-descriptions-item :label="$t('qms.capa.registered')">{{ detail.createByName }} {{ detail.createTime }}</a-descriptions-item>
          <a-descriptions-item :label="$t('qms.ncr.doneTime')">{{ detail.doneTime || '-' }}</a-descriptions-item>
        </a-descriptions>
        <template v-if="detail.lines?.length">
          <div class="section-title">{{ $t('qms.ncr.review') }}</div>
          <a-descriptions :column="{ xs: 1, sm: 2 }" size="small" bordered>
            <a-descriptions-item :label="$t('qms.ncr.responsibility')"><DictTag type="qms_responsibility" :value="detail.responsibility" /></a-descriptions-item>
            <a-descriptions-item :label="$t('qms.ncr.pendingQty')">{{ formatQty(detail.pendingQty) }} {{ detail.unit }}</a-descriptions-item>
            <a-descriptions-item :label="$t('qms.ncr.opinion')" :span="2">{{ detail.reviewOpinion || '-' }}</a-descriptions-item>
          </a-descriptions>
          <a-table row-key="id" size="small" class="lines" :columns="lineColumns" :data-source="detail.lines" :pagination="false">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'disposition'"><DictTag type="qms_disposition" :value="record.disposition" /></template>
              <template v-else-if="column.key === 'qty'">{{ formatQty(record.qty) }}</template>
              <template v-else-if="column.key === 'result'">
                {{ record.executed === 1 ? record.resultNote || '-' : pendingText }}
                <span v-if="record.reworkWoNo">{{ $t('qms.ncr.reworkWo', { no: record.reworkWoNo }) }}</span>
                <span v-else-if="record.reworkWarehouseName" class="sub-text">{{ $t('qms.ncr.reworkWarehouse') }}: {{ record.reworkWarehouseName }}</span>
              </template>
            </template>
          </a-table>
        </template>
        <template v-if="detail.inspectionId">
          <div class="section-title">{{ $t('qms.ncr.inspectionPhotos') }}</div>
          <AttachmentPanel biz-type="mes_inspection" :biz-id="detail.inspectionId" thumbnails silent />
        </template>
        <div class="section-title">{{ $t('mes.wo.tab.attachment') }}</div>
        <AttachmentPanel biz-type="qms_ncr" :biz-id="detail.id" :editable="userStore.hasPerm(['qms:ncr:add', 'qms:ncr:edit'])" thumbnails />
      </template>
    </SubPage>

    <InstanceDetailDrawer v-model:open="flowOpen" :instance-id="detail?.flowInstanceId" />
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { message } from 'ant-design-vue'
import { useI18n } from 'vue-i18n'
import { PlusOutlined } from '@ant-design/icons-vue'
import AttachmentPanel from '@/components/AttachmentPanel.vue'
import DictTag from '@/components/DictTag.vue'
import FormDrawer from '@/components/FormDrawer.vue'
import SubPage from '@/components/SubPage.vue'
import TableToolbar from '@/components/TableToolbar.vue'
import PartnerSelect from '@/components/scm/PartnerSelect.vue'
import MaterialSelect from '@/components/wms/MaterialSelect.vue'
import InstanceDetailDrawer from '@/components/workflow/InstanceDetailDrawer.vue'
import { addNcr, cancelNcr, deleteNcr, getNcr, pageNcr } from '@/api/qms'
import NcrReviewModal from './NcrReviewModal.vue'
import NcrSortModal from './NcrSortModal.vue'
import { formatQty } from '@/components/wms/wms'
import { useColumns } from '@/composables/useColumns'
import TableActions from '@/components/common/TableActions.vue'
import { actionColumn, subTextWidth } from '@/components/common/tableActions'
import { useDict } from '@/composables/useDict'
import { useFormDrawer } from '@/composables/useFormDrawer'
import { useTable } from '@/composables/useTable'
import { useUserStore } from '@/store/user'
import { toOptions } from '@/utils/dict'

import { NcrSource, NcrStatus } from '@/constants/enums'
/** 不合格品处理（MRB）：检验不合格自动生成，也可手工登记；评审处置后联动库存与工单 */
const dict = useDict('qms_ncr_source', 'qms_ncr_status', 'qms_disposition', 'qms_responsibility', 'mes_defect_type')
const { t } = useI18n()
const router = useRouter()
const route = useRoute()
const userStore = useUserStore()
const attachRef = ref()

const columns = [
  { title: t('qms.ncr.no'), key: 'ncrNo', width: 170 },
  { title: t('qms.ncr.sourceDoc'), key: 'source', width: subTextWidth(180, t('mes.wo.detailTitle', { no: 'SC202611020002' })) },
  { title: t('mes.wo.material'), key: 'material', width: 230 },
  { title: t('qms.ncr.description'), key: 'description', width: 200, ellipsis: true },
  { title: t('qms.ncr.dispResp'), key: 'disposition', width: 150, dict: 'qms_disposition' },
  { title: t('common.field.status'), key: 'status', width: 100, dict: 'qms_ncr_status' },
  actionColumn(2, [t('common.action.view')])
]
const { checked, visibleColumns, scrollX } = useColumns(columns, 'qms-ncr')
const query = reactive({ status: undefined, keyword: undefined })
const { list, loading, size, pagination, load, search, onTableChange } = useTable(pageNcr, query)
onMounted(load)

// 手工登记不提供「检验不合格」来源
// 检验来源由检验不合格自动生成，手工登记时显示为禁用并说明
const sourceOptions = computed(() =>
  toOptions(dict.qms_ncr_source).map((o) => (o.value !== NcrSource.INSPECTION ? o : { ...o, label: t('qms.ncr.inspectionSourceHint', { label: o.label }), disabled: true }))
)
const rules = {
  source: [{ required: true, message: t('qms.capa.sourceRequired') }],
  materialId: [{ required: true, message: t('mes.supplementForm.materialRequired') }],
  qty: [{ required: true, message: t('mes.wo.qtyRequired') }],
  description: [{ required: true, whitespace: true, message: t('qms.ncr.descriptionRequired') }]
}
const drawer = useFormDrawer({
  emptyForm: () => ({ source: 'PRODUCTION', materialId: undefined, qty: undefined, woNo: '', batchNo: '', supplierId: undefined, defectType: undefined, description: '' }),
  afterSave: (id) => attachRef.value?.flush(id),
  create: addNcr,
  update: () => Promise.resolve(),
  toPayload: (f) => ({ ...f, woNo: f.woNo || null, batchNo: f.batchNo || null }),
  onSuccess: load
})
const { formRef, form } = drawer

// ---------------------------------------------------------------- 评审、录入挑选结果
const reviewRef = ref()
const sortRef = ref()
function onHandled() {
  load()
  if (detailOpen.value) refreshDetail()
}

// ---------------------------------------------------------------- 详情
const detailOpen = ref(false)
const detail = ref()
const flowOpen = ref(false)
/** 已执行过部分处置（挑选后重新评审）的不能取消、删除 */
const partlyExecuted = computed(() => !!detail.value?.lines?.some((l) => l.executed === 1))
const pendingText = computed(() =>
  detail.value?.status === NcrStatus.APPROVING ? t('qms.ncr.approving') : detail.value?.status === NcrStatus.SORTING ? t('qms.ncr.sortPending') : t('qms.ncr.notExecuted')
)
const lineColumns = [
  { title: t('qms.ncr.disposition'), key: 'disposition', width: 110 },
  { title: t('common.field.quantity'), key: 'qty', width: 100, align: 'right' },
  { title: t('qms.ncr.result'), key: 'result' }
]
const dispositionsOf = (r) => (r.lines?.length ? [...new Set(r.lines.map((l) => l.disposition))] : [r.disposition])

async function openDetail(id) {
  detail.value = await getNcr(id)
  detailOpen.value = true
}
// 从服务工单等页面带 ?id= 打开详情（页面保持在多标签页中，切到其他页面时不处理）
const path = route.path
watch(() => route.query.id, (id) => id && route.path === path && openDetail(Number(id)), { immediate: true })
async function refreshDetail() {
  if (detail.value) detail.value = await getNcr(detail.value.id)
}
async function cancel() {
  await cancelNcr(detail.value.id)
  message.success(t('mes.ecn.cancelled'))
  refreshDetail()
  load()
}
async function remove() {
  await deleteNcr(detail.value.id)
  message.success(t('common.msg.deleted'))
  detailOpen.value = false
  load()
}
</script>

<style scoped>
.filter {
  width: 140px;
}
.filter-wide {
  width: 260px;
}
.block {
  margin-bottom: 16px;
}
.full {
  width: 100%;
}
.sub-text {
  color: var(--app-text-3);
  font-size: 12px;
}
.desc {
  margin-left: 4px;
}
.lines {
  margin-top: 12px;
}
.section-title {
  margin: 8px 0;
  font-weight: 600;
}
</style>
