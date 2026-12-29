<template>
  <div class="table-page">
    <a-card :bordered="false" class="page-card table-card">
      <TableToolbar v-model:size="size" v-model:checked="checked" :columns="columns" @refresh="load">
        <a-select v-model:value="query.type" :placeholder="$t('mes.inspection.type')" allow-clear :options="toOptions(dict.mes_qc_type)" class="filter" @change="search" />
        <a-select v-model:value="query.result" :placeholder="$t('mes.inspection.result')" allow-clear :options="toOptions(dict.mes_qc_result)" class="filter" @change="search" />
        <a-select v-model:value="query.status" :placeholder="$t('common.field.status')" allow-clear :options="statusOptions" class="filter" @change="search" />
        <a-input-search v-model:value="query.keyword" :placeholder="$t('mes.inspection.keywordPh')" allow-clear class="filter-wide" @search="search" />
        <a-range-picker v-model:value="query.range" value-format="YYYY-MM-DD" @change="search" />
        <template #extra>
          <a-button v-perm="'mes:qc:add'" type="primary" @click="drawer.openCreate()">
            <template #icon><PlusOutlined /></template>{{ $t('mes.inspection.add') }}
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
          <template v-if="column.key === 'inspNo'">
            <a @click="openDetail(record)">{{ record.inspNo }}</a>
            <div><DictTag type="mes_qc_type" :value="record.type" /><span v-if="record.planName" class="sub-text">{{ record.planName }}</span></div>
          </template>
          <template v-else-if="column.key === 'source'">
            <div>{{ record.sourceNo || '-' }}</div>
            <div class="sub-text">{{ record.supplierName || (record.opName ? $t('mes.inspection.opName', { name: record.opName }) : record.woNo ? $t('mes.inspection.wo') : '') }}</div>
          </template>
          <template v-else-if="column.key === 'material'">
            <div>{{ record.materialCode }} {{ record.materialName }}</div>
            <div class="sub-text">{{ record.batchNo ? $t('mes.inspection.batchNo', { no: record.batchNo }) : '' }}</div>
          </template>
          <template v-else-if="column.key === 'qty'">
            {{ $t('mes.inspection.inspectSample', { inspect: formatQty(record.inspectQty), sample: formatQty(record.sampleQty) }) }}
            <div :class="['sub-text', { danger: Number(record.defectQty) > 0 }]">
              {{ $t('mes.inspection.defectN', { n: formatQty(record.defectQty) }) }}<template v-if="record.rejectQty != null"> · Ac {{ record.acceptQty }} / Re {{ record.rejectQty }}</template>
            </div>
          </template>
          <template v-else-if="column.key === 'result'">
            <DictTag v-if="record.result" type="mes_qc_result" :value="record.result" />
            <a-tag v-if="record.status === InspectionStatus.PENDING" color="blue" :bordered="false">{{ $t('mes.inspection.pending') }}</a-tag>
            <a-tag v-else-if="record.status === InspectionStatus.DRAFT" color="orange" :bordered="false">{{ $t('mes.inspection.draft') }}</a-tag>
            <div v-if="record.defectType" class="sub-text"><DictTag type="mes_defect_type" :value="record.defectType" /></div>
          </template>
          <template v-else-if="column.key === 'inspectDate'">
            {{ record.inspectDate }}
            <div v-if="record.status !== InspectionStatus.PENDING" class="sub-text">{{ record.createByName }}</div>
          </template>
          <template v-else-if="column.key === 'action'">
            <TableActions :actions="rowActions(record)" />
          </template>
        </template>
      </a-table>
    </a-card>

    <FormDrawer :drawer="drawer" :create-title="$t('mes.inspection.addTitle')" :edit-title="$t('mes.inspection.editTitle')" width="min(1100px, 100vw)" page>
      <a-form ref="formRef" :model="form" :rules="rules" layout="vertical">
        <a-row :gutter="16">
          <a-col :xs="24" :sm="12">
            <a-form-item :label="$t('mes.inspection.type')" name="type">
              <a-radio-group v-model:value="form.type" :options="toOptions(dict.mes_qc_type)" />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="6">
            <a-form-item :label="form.type === QcType.IQC ? $t('mes.inspection.receiptNo') : form.type === QcType.OQC ? $t('mes.inspection.deliveryNo') : $t('mes.inspection.woNo')" name="sourceNo" :extra="sourceExtra">
              <a-input v-model:value="form.sourceNo" :maxlength="32" :placeholder="form.type === QcType.FAI ? '' : $t('mes.woDocForm.optional')" @blur="loadOps" />
            </a-form-item>
          </a-col>
          <a-col v-if="form.type === QcType.FAI" :xs="24" :sm="6">
            <a-form-item :label="$t('mes.wo.op')" name="woOpId">
              <a-select v-model:value="form.woOpId" :options="opOptions" :placeholder="$t('mes.inspection.woFirst')" />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="12">
            <a-form-item :label="$t('mes.wo.material')" name="materialId">
              <MaterialSelect v-model:value="form.materialId" :label="form.materialLabel" />
            </a-form-item>
          </a-col>
          <a-col :xs="12" :sm="6">
            <a-form-item :label="$t('mes.woDocForm.batchNo')" name="batchNo">
              <a-input v-model:value="form.batchNo" :maxlength="64" />
            </a-form-item>
          </a-col>
          <a-col :xs="12" :sm="6">
            <a-form-item :label="$t('mes.inspection.inspectQty')" name="inspectQty">
              <a-input-number v-model:value="form.inspectQty" :disabled="form.status === InspectionStatus.PENDING && form.type === QcType.IQC && !!form.sourceNo" :min="0" class="full" />
            </a-form-item>
          </a-col>
          <a-col :xs="12" :sm="6">
            <a-form-item :label="$t('mes.inspection.inspectDate')" name="inspectDate">
              <a-date-picker v-model:value="form.inspectDate" value-format="YYYY-MM-DD" class="full" />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="12">
            <a-form-item :label="$t('mes.inspection.defectDesc')" name="defectDesc">
              <a-input v-model:value="form.defectDesc" :maxlength="255" />
            </a-form-item>
          </a-col>
        </a-row>

        <!-- 按检验方案逐项录入 -->
        <a-alert v-if="matchState === 'loading'" type="info" class="block" show-icon :message="$t('mes.inspection.matchingPlan')" />
        <a-alert v-else-if="matchState === 'error'" type="error" class="block" show-icon :message="$t('mes.inspection.matchFailed')">
          <template #action><a @click="rematch">{{ $t('mes.inspection.retryMatch') }}</a></template>
        </a-alert>
        <a-alert v-else-if="matchState === 'changed'" type="warning" class="block" show-icon :message="$t('mes.inspection.planChanged')">
          <template #action><a @click="reenterPlan">{{ $t('mes.inspection.reenterPlan') }}</a></template>
        </a-alert>
        <a-alert v-else-if="missingPlan" type="warning" class="block" show-icon :message="$t('mes.inspection.missingPlan')">
          <template #action><a @click="switchManual">{{ $t('mes.inspection.toManual') }}</a></template>
        </a-alert>
        <template v-else-if="usePlan">
          <a-alert type="info" show-icon class="block">
            <template #message>
              {{ $t('mes.inspection.planHead', { name: match.plan.name, sampling: samplingText(match.plan) }) }}
              <template v-if="match.sampleCode">{{ $t('mes.inspection.sampleCodePart', { code: match.sampleCode }) }}</template>
              {{ $t('mes.inspection.sampleLabel') }} <b>{{ formatQty(match.sampleQty) }}</b> {{ $t('mes.inspection.sampleTail', { ac: match.acceptQty, re: match.rejectQty }) }}
              <a class="switch-link" @click="switchManual">{{ $t('mes.inspection.toManual') }}</a>
            </template>
          </a-alert>
          <a-table row-key="planItemId" size="small" :columns="itemColumns" :data-source="form.items" :pagination="false" :scroll="{ x: 900 }">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'name'">
                {{ record.name }}
                <a-tag v-if="record.critical" color="red" :bordered="false">{{ $t('mes.inspection.critical') }}</a-tag>
              </template>
              <template v-else-if="column.key === 'spec'">{{ specText(record) }}</template>
              <template v-else-if="column.key === 'input'">
                <a-input
                  v-if="record.method === ItemMethod.QUANTITATIVE"
                  v-model:value="record.measuredText"
                  :placeholder="$t('mes.inspection.measuredPh', { n: requiredMeasured })"
                />
                <a-input
                  v-else v-model:value="record.defectCount" inputmode="numeric" pattern="[0-9]*"
                  :status="invalidCount(record) ? 'error' : undefined"
                  :addon-before="$t('mes.inspection.fail')" :addon-after="$t('mes.inspection.pcs')" class="full"
                />
              </template>
              <template v-else-if="column.key === 'judge'">
                <template v-if="record.method === ItemMethod.QUANTITATIVE">
                  <span :class="['sub-text', { danger: parseMeasured(record.measuredText).length !== requiredMeasured }]">{{ $t('mes.inspection.measuredCount', { n: parseMeasured(record.measuredText).length, total: requiredMeasured }) }}</span>
                  <span :class="{ danger: defectsOf(record) > 0 }">{{ $t('mes.inspection.outOfSpec', { n: defectsOf(record) }) }}</span>
                </template>
                <a-tag v-else-if="missingDefectCount(record) || invalidCount(record)">{{ $t('mes.inspection.awaitResult') }}</a-tag>
                <a-tag v-else :color="defectsOf(record) > 0 ? 'red' : 'green'" :bordered="false">{{ defectsOf(record) > 0 ? $t('mes.inspection.fail') : $t('mes.inspection.pass') }}</a-tag>
              </template>
            </template>
          </a-table>
          <div class="judge">
            {{ $t('mes.inspection.defectTotal') }} <b>{{ defectQty }}</b>{{ $t('mes.inspection.judgeLabel') }}
            <a-tag v-if="form.items.some(invalidCount)" color="red">{{ $t('mes.inspection.defectCountInvalid') }}</a-tag>
            <a-tag v-else-if="form.items.some(missingDefectCount)">{{ $t('mes.inspection.awaitResult') }}</a-tag>
            <a-tag v-else :color="planResult === QcResult.FAIL ? 'red' : 'green'">{{ planResult === QcResult.FAIL ? $t('mes.inspection.fail') : $t('mes.inspection.pass') }}</a-tag>
            <span v-if="planResult === QcResult.FAIL" class="sub-text">{{ [QcType.IQC, QcType.OQC].includes(form.type) ? $t('mes.inspection.failTipIqc') : $t('mes.inspection.failTip') }}</span>
          </div>
        </template>

        <!-- 手工判定 -->
        <template v-else>
          <a-alert v-if="match?.plan" type="warning" show-icon class="block">
            <template #message>
              {{ $t('mes.inspection.manualHead', { name: match.plan.name }) }} <a class="switch-link" @click="form.manual = false">{{ $t('mes.inspection.toPlan') }}</a>
            </template>
          </a-alert>
          <a-row :gutter="16">
            <a-col :xs="12" :sm="6">
              <a-form-item :label="$t('mes.inspection.sampleQty')" name="sampleQty">
                <a-input-number v-model:value="form.sampleQty" :min="0" class="full" />
              </a-form-item>
            </a-col>
            <a-col :xs="12" :sm="6">
              <a-form-item :label="$t('mes.inspection.defectQty')" name="defectQty">
                <a-input-number v-model:value="form.defectQty" :min="0" class="full" />
              </a-form-item>
            </a-col>
            <a-col :xs="24" :sm="12">
              <a-form-item :label="$t('mes.inspection.result')" name="result">
                <a-radio-group v-model:value="form.result" :options="toOptions(dict.mes_qc_result)" />
              </a-form-item>
            </a-col>
          </a-row>
        </template>

        <a-form-item :label="$t('mes.inspection.defects')" :extra="$t('mes.inspection.defectsExtra')" class="defects">
          <div v-for="(d, i) in form.defects" :key="i" class="defect-row">
            <a-select v-model:value="d.defectType" :placeholder="$t('mes.inspection.defectTypePh')" :options="defectOptions(d)" class="defect-type" />
            <a-input-number v-model:value="d.qty" :min="0" :placeholder="$t('mes.inspection.defectQty')" class="defect-qty" />
            <a-button type="text" danger :aria-label="$t('common.action.delete')" @click="form.defects.splice(i, 1)"><template #icon><DeleteOutlined /></template></a-button>
          </div>
          <a-button type="dashed" size="small" @click="form.defects.push({ defectType: undefined, qty: undefined })"><template #icon><PlusOutlined /></template>{{ $t('mes.inspection.addDefect') }}</a-button>
        </a-form-item>
        <a-form-item :label="$t('mes.wo.tab.attachment')">
          <AttachmentPanel ref="attachRef" biz-type="mes_inspection" :biz-id="form.id" editable deferred thumbnails />
        </a-form-item>
      </a-form>
    </FormDrawer>

    <SubPage :open="detailOpen" :title="detail ? $t('mes.inspection.detailTitle', { no: detail.inspNo }) : ''" width="min(980px, 100vw)" @close="detailOpen = false">
      <template v-if="detail">
        <a-descriptions :column="{ xs: 1, sm: 3 }" size="small" bordered class="block">
          <a-descriptions-item :label="$t('mes.inspection.type')"><DictTag type="mes_qc_type" :value="detail.type" /></a-descriptions-item>
          <a-descriptions-item :label="$t('mes.inspection.source')">{{ detail.sourceNo || '-' }} {{ detail.supplierName || '' }}</a-descriptions-item>
          <a-descriptions-item :label="$t('mes.inspection.conclusion')">
            <DictTag type="mes_qc_result" :value="detail.result" />
            <a-tag v-if="detail.status !== InspectionStatus.CONFIRMED" color="orange" :bordered="false">{{ $t('mes.inspection.draft') }}</a-tag>
          </a-descriptions-item>
          <a-descriptions-item :label="$t('mes.wo.material')">{{ detail.materialCode }} {{ detail.materialName }}</a-descriptions-item>
          <a-descriptions-item :label="$t('mes.woDocForm.batch')">{{ detail.batchNo || '-' }}</a-descriptions-item>
          <a-descriptions-item :label="$t('mes.wo.op')">{{ detail.opName || '-' }}</a-descriptions-item>
          <a-descriptions-item :label="$t('common.field.quantity')">{{ $t('mes.inspection.inspectSampleDefect', { inspect: formatQty(detail.inspectQty), sample: formatQty(detail.sampleQty), defect: formatQty(detail.defectQty) }) }}<span v-if="Number(detail.revokedQty)" class="danger">{{ $t('mes.inspection.revokedQty', { n: formatQty(detail.revokedQty) }) }}</span></a-descriptions-item>
          <a-descriptions-item :label="$t('mes.inspection.plan')">
            {{ detail.planName || $t('mes.inspection.manual') }}
            <span v-if="detail.rejectQty != null" class="sub-text">{{ detail.sampleCode ? $t('mes.inspection.codePrefix', { code: detail.sampleCode }) : '' }}Ac {{ detail.acceptQty }} / Re {{ detail.rejectQty }}</span>
          </a-descriptions-item>
          <a-descriptions-item :label="$t('mes.inspection.inspectDate')">{{ detail.inspectDate }} {{ detail.createByName }}</a-descriptions-item>
          <a-descriptions-item v-if="detail.defects?.length || detail.defectType || detail.defectDesc" :label="$t('mes.inspection.defect')" :span="3">
            <template v-if="detail.defects?.length">
              <span v-for="d in detail.defects" :key="d.defectType" class="defect-tag"><DictTag type="mes_defect_type" :value="d.defectType" />{{ formatQty(d.qty) }}</span>
            </template>
            <DictTag v-else-if="detail.defectType" type="mes_defect_type" :value="detail.defectType" /> {{ detail.defectDesc }}
          </a-descriptions-item>
        </a-descriptions>
        <a-table v-if="detail.items?.length" row-key="id" size="small" :columns="itemViewColumns" :data-source="detail.items" :pagination="false" :scroll="{ x: 800 }">
          <template #bodyCell="{ column, record }">
            <template v-if="column.key === 'name'">
              {{ record.name }}
              <a-tag v-if="record.critical === 1" color="red" :bordered="false">{{ $t('mes.inspection.critical') }}</a-tag>
            </template>
            <template v-else-if="column.key === 'spec'">{{ specText(record) }}</template>
            <template v-else-if="column.key === 'measured'">
              <template v-if="record.measured">
                <span v-for="(v, i) in parseMeasured(record.measured)" :key="i" :class="['measured', { danger: outOfSpec(v, record) }]">{{ v }}</span>
              </template>
              <span v-else class="sub-text">-</span>
            </template>
            <template v-else-if="column.key === 'result'">
              <!-- 定性项目显示不合格数，定量项目按实测值判定（超差的实测值标红） -->
              <a-tag v-if="record.result === QcResult.FAIL" color="red" :bordered="false">
                {{ record.defectCount != null ? $t('mes.inspection.failN', { n: record.defectCount }) : $t('mes.inspection.fail') }}
              </a-tag>
              <a-tag v-else color="green" :bordered="false">{{ $t('mes.inspection.pass') }}</a-tag>
            </template>
          </template>
        </a-table>
        <div class="section-title">{{ $t('mes.wo.tab.attachment') }}</div>
        <AttachmentPanel biz-type="mes_inspection" :biz-id="detail.id" :editable="userStore.hasPerm(['mes:qc:add', 'mes:qc:edit'])" thumbnails />
      </template>
    </SubPage>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { message } from 'ant-design-vue'
import { DeleteOutlined, PlusOutlined } from '@ant-design/icons-vue'
import { useI18n } from 'vue-i18n'
import AttachmentPanel from '@/components/AttachmentPanel.vue'
import DictTag from '@/components/DictTag.vue'
import FormDrawer from '@/components/FormDrawer.vue'
import SubPage from '@/components/SubPage.vue'
import TableToolbar from '@/components/TableToolbar.vue'
import MaterialSelect from '@/components/wms/MaterialSelect.vue'
import { outOfSpec, parseMeasured, samplingText, specText } from '@/components/qms/qms'
import { addInspection, confirmInspection, deleteInspection, getInspection, pageInspection, updateInspection } from '@/api/mes/base'
import { getWo, pageWo } from '@/api/mes/wo'
import { matchPlan } from '@/api/qms'
import { planChanged, matchItems, missingDefectCount, invalidDefectCount, sampleCount, MAX_MEASURED } from '@/utils/inspectionPlan'
import { useColumns } from '@/composables/useColumns'
import TableActions from '@/components/common/TableActions.vue'
import { actionColumn } from '@/components/common/tableActions'
import { useDict } from '@/composables/useDict'
import { useFormDrawer } from '@/composables/useFormDrawer'
import { useTable } from '@/composables/useTable'
import { toOptions } from '@/utils/dict'
import { formatQty, today } from '@/components/wms/wms'
import { useAction } from '@/composables/useAction'
import { useUserStore } from '@/store/user'

import { InspectionStatus, ItemMethod, QcResult, QcType } from '@/constants/enums'
/** 质量检验：来料、过程、成品、首件；有检验方案时按方案抽样并逐项录入，自动判定 */
const dict = useDict('mes_qc_type', 'mes_qc_result', 'mes_defect_type')
const { t } = useI18n()
const userStore = useUserStore()
const attachRef = ref()

const columns = [
  { title: t('mes.inspection.noType'), key: 'inspNo', width: 190 },
  { title: t('mes.inspection.source'), key: 'source', width: 180 },
  { title: t('mes.wo.material'), key: 'material', width: 210 },
  { title: t('common.field.quantity'), key: 'qty', width: 220 },
  { title: t('mes.inspection.conclusion'), key: 'result', width: 110, dict: 'mes_qc_result' },
  { title: t('mes.inspection.inspectDate'), key: 'inspectDate', width: 120 },
  // 已确认：查看；草稿：编辑、确认、删除
  actionColumn(3, [t('common.action.view')])
]
const { checked, visibleColumns, scrollX } = useColumns(columns, 'mes-inspection')
const statusOptions = [
  { value: InspectionStatus.PENDING, label: t('mes.inspection.pending') },
  { value: InspectionStatus.DRAFT, label: t('mes.inspection.draft') },
  { value: InspectionStatus.CONFIRMED, label: t('mes.inspection.confirmed') }
]
const route = useRoute()
const query = reactive({ type: undefined, result: undefined, status: undefined, keyword: undefined, range: undefined })
const { list, loading, size, pagination, load, search, onTableChange } = useTable(pageInspection, query, {
  params: ({ range, ...rest }) => ({ ...rest, beginDate: range?.[0], endDate: range?.[1] })
})
onMounted(() => {
  // 首页待办「检验单待确认」「待检任务」链接带 status
  if (route.query.status) query.status = route.query.status
  load()
})

const confirmTitle = (r) =>
  r.result === QcResult.FAIL ? t('mes.inspection.confirmFail') : t('mes.inspection.confirmPass')

const rowActions = (record) => {
  const confirmed = record.status === InspectionStatus.CONFIRMED
  const pending = record.status === InspectionStatus.PENDING
  return [
    { type: 'view', show: confirmed, onClick: () => openDetail(record) },
    { type: 'audit', key: 'inspect', label: t('mes.inspection.inspect'), show: pending, perm: 'mes:qc:edit', onClick: () => drawer.openEdit(record) },
    { type: 'edit', show: !confirmed && !pending, perm: 'mes:qc:edit', onClick: () => drawer.openEdit(record) },
    { type: 'confirm', label: t('mes.plan.confirm'), show: !confirmed && !pending, perm: 'mes:qc:edit', confirm: confirmTitle(record), onClick: () => confirm(record.id, record.revision) },
    { type: 'delete', show: !confirmed && !record.outsourceLogId, perm: 'mes:qc:remove', confirm: t('mes.inspection.confirmDelete'), onClick: () => remove(record.id) }
  ]
}

// ---------------------------------------------------------------- 表单
const rules = computed(() => ({
  type: [{ required: true, message: t('mes.inspection.typeRequired') }],
  sourceNo: form.value.type === QcType.FAI ? [{ required: true, whitespace: true, message: t('mes.inspection.woNoRequired') }] : [],
  woOpId: [{ required: true, message: t('mes.inspection.opRequired') }],
  materialId: [{ required: true, message: t('mes.supplementForm.materialRequired') }],
  inspectQty: [{ required: true, message: t('mes.inspection.inspectQtyRequired') }],
  sampleQty: [{ required: true, message: t('mes.inspection.sampleQtyRequired') }],
  result: [{ required: true, message: t('mes.inspection.resultRequired') }],
  inspectDate: [{ required: true, message: t('mes.inspection.inspectDateRequired') }]
}))
const BASE_FIELDS = ['type', 'sourceNo', 'woOpId', 'materialId', 'batchNo', 'inspectQty', 'defectDesc', 'inspectDate', 'remark']
const blank = (v) => (v === '' || v === undefined ? null : v)
const drawer = useFormDrawer({
  emptyForm: () => ({
    id: undefined, type: QcType.IQC, sourceNo: '', woOpId: undefined, materialId: undefined, batchNo: '', inspectQty: undefined,
    sampleQty: undefined, defectQty: 0, result: 'PASS', defects: [], defectDesc: '', inspectDate: today(), remark: '',
    manual: false, items: []
  }),
  fetch: async (record) => {
    const r = await getInspection(record.id)
    return {
      ...r,
      materialLabel: `${record.materialCode} ${record.materialName}`,
      defects: (r.defects || []).map((d) => ({ defectType: d.defectType, qty: Number(d.qty) })),
      inspectQty: Number(r.inspectQty),
      sampleQty: Number(r.sampleQty),
      defectQty: Number(r.defectQty),
      // 待检任务：结论待填写，检验日期默认今天
      result: r.result || undefined,
      inspectDate: r.status === InspectionStatus.PENDING ? today() : r.inspectDate,
      manual: r.status !== InspectionStatus.PENDING && !r.planId,
      items: r.items || []
    }
  },
  // 选了不良类型的要填数量，空行忽略
  beforeSubmit: () => {
    if (matchState.value === 'changed' || (usePlan.value && form.value.items.some(missingDefectCount))) {
      message.warning(t(matchState.value === 'changed' ? 'mes.inspection.planChanged' : 'mes.inspection.defectCountRequired'))
      return false
    }
    if (matchState.value !== 'ready' || missingPlan.value) {
      message.warning(t(missingPlan.value ? 'mes.inspection.missingPlan' : matchState.value === 'error' ? 'mes.inspection.matchFailed' : 'mes.inspection.matchingPlan'))
      return false
    }
    if (usePlan.value && form.value.items.some(invalidCount)) {
      message.warning(t('mes.inspection.defectCountInvalid'))
      return false
    }
    if (form.value.defects.every((d) => !d.defectType || Number(d.qty) > 0)) return true
    message.warning(t('mes.inspection.defectQtyRequired'))
    return false
  },
  afterSave: (id) => attachRef.value?.flush(id),
  create: addInspection,
  update: updateInspection,
  toPayload: (f) => {
    const payload = Object.fromEntries(BASE_FIELDS.map((k) => [k, blank(f[k])]))
    payload.revision = f.revision
    if (f.type !== QcType.FAI) payload.woOpId = null
    payload.defects = f.defects.filter((d) => d.defectType)
    if (usePlan.value) {
      return {
        ...payload,
        planId: match.value.plan.id,
        planRevision: match.value.plan.revision,
        reenterPlan: !!f.reviewedPlan,
        items: f.items.map((i) => ({
          planItemId: i.planItemId,
          measured: i.method === ItemMethod.QUANTITATIVE ? parseMeasured(i.measuredText) : null,
          defectCount: i.method === ItemMethod.QUALITATIVE ? Number(i.defectCount) : null
        }))
      }
    }
    return { ...payload, manualFromPlanId: f.manualFromPlanId, sampleQty: f.sampleQty, defectQty: f.defectQty ?? 0, result: f.result }
  },
  onSuccess: load
})
const { formRef, form } = drawer
/** 每种不良一行，已选的不能重复选 */
const defectOptions = (row) =>
  toOptions(dict.mes_defect_type).map((o) => ({ ...o, disabled: form.value.defects.some((d) => d !== row && d.defectType === o.value) }))

const sourceExtra = computed(() =>
  form.value.type === QcType.IQC ? t('mes.inspection.extraIqc') : form.value.type === QcType.OQC ? t('mes.inspection.extraOqc') : form.value.type === QcType.FAI ? t('mes.inspection.extraFai') : t('mes.inspection.extraWo')
)

// 首件检验：按工单号加载工序
const opOptions = ref([])
async function loadOps() {
  if (form.value.type !== QcType.FAI || !form.value.sourceNo?.trim()) return
  const page = await pageWo({ woNo: form.value.sourceNo.trim(), size: 5 })
  const wo = page.records.find((w) => w.woNo === form.value.sourceNo.trim())
  if (!wo) {
    opOptions.value = []
    return
  }
  const d = await getWo(wo.id)
  opOptions.value = d.ops.map((o) => ({ value: o.id, label: o.firstArticle === 1 ? t('mes.inspection.opFai', { seq: o.seq, name: o.name }) : `${o.seq} ${o.name}` }))
  if (!form.value.materialId) {
    form.value.materialId = d.materialId
    form.value.materialLabel = `${d.materialCode} ${d.materialName}`
  }
}
watch(() => form.value.type, loadOps)
watch(() => drawer.open.value, (open) => open && form.value.type === QcType.FAI && loadOps())

// 检验方案匹配：类型、物料、送检数量变化时重新匹配
const match = ref(null)
const matchState = ref('idle')
const missingPlan = computed(() => matchState.value === 'ready' && !!form.value.planId && !match.value?.plan && !form.value.manual)
function switchManual() {
  const f = form.value
  f.manualFromPlanId = f.planId || match.value?.plan?.id
  Object.assign(f, { manual: true, sampleQty: undefined, defectQty: undefined, result: undefined })
}

let matchSeq = 0
async function rematch() {
  const f = form.value
  if (!drawer.open.value || !f.type || !f.materialId || !(Number(f.inspectQty) > 0)) {
    match.value = null
    return
  }
  const seqNo = ++matchSeq
  matchState.value = 'loading'
  let m
  try {
    m = await matchPlan({ type: f.type, materialId: f.materialId, lotQty: f.inspectQty })
  } catch {
    if (seqNo === matchSeq) matchState.value = 'error'
    return
  }
  if (seqNo !== matchSeq || f !== form.value) return
  match.value = m
  if (m?.plan && planChanged(f, f.items, m.plan, f.reviewedPlan)) {
    matchState.value = 'changed'
    return
  }
  if (m?.plan) f.items = matchItems(m.plan, f.items)
  matchState.value = 'ready'
}

function reenterPlan() {
  const plan = match.value.plan
  const f = form.value
  f.reviewedPlan = { planId: plan.id, planRevision: plan.revision }
  f.manual = false
  f.items = matchItems(plan, [])
  matchState.value = 'ready'
}

let timer
watch(
  () => [drawer.open.value, form.value, form.value.type, form.value.materialId, form.value.inspectQty],
  () => {
    clearTimeout(timer)
    ++matchSeq
    const f = form.value
    const ready = drawer.open.value && f.type && f.materialId && Number(f.inspectQty) > 0
    matchState.value = ready ? 'loading' : 'idle'
    match.value = null
    if (ready) timer = setTimeout(rematch, 300)
  },
  { flush: 'sync' }
)
/** 确认前每个定量项目应录入的实测值个数（与后端 MesInspectionService.checkMeasured 一致，最多 200 个），草稿可以少录 */
const requiredMeasured = computed(() => Math.max(1, Math.min(sampleCount(match.value?.sampleQty), MAX_MEASURED)))
const usePlan = computed(() => !!match.value?.plan && !form.value.manual)

const invalidCount = (item) => invalidDefectCount(item, match.value?.sampleQty)
function defectsOf(item) {
  if (item.method === ItemMethod.QUANTITATIVE) return parseMeasured(item.measuredText).filter((v) => outOfSpec(v, item)).length
  return invalidCount(item) ? 0 : Number(item.defectCount || 0)
}
const planDefects = computed(() => (form.value.items || []).reduce((s, i) => s + defectsOf(i), 0))
const defectQty = computed(() => Math.min(planDefects.value, Number(match.value?.sampleQty) || 0))
const planResult = computed(() => {
  const criticalFail = (form.value.items || []).some((i) => i.critical && defectsOf(i) > 0)
  return criticalFail || planDefects.value >= Number(match.value?.rejectQty ?? 1) ? 'FAIL' : 'PASS'
})

const itemColumns = [
  { title: t('mes.inspection.item'), key: 'name', width: 160 },
  { title: t('mes.inspection.spec'), key: 'spec', width: 180 },
  { title: t('mes.inspection.inputResult'), key: 'input', width: 380 },
  { title: t('mes.inspection.judge'), key: 'judge', width: 160 }
]
const itemViewColumns = [
  { title: t('mes.inspection.item'), key: 'name', width: 160 },
  { title: t('mes.inspection.spec'), key: 'spec', width: 160 },
  { title: t('mes.inspection.measured'), key: 'measured' },
  { title: t('mes.inspection.itemResult'), key: 'result', width: 120 }
]

const confirm = useAction(confirmInspection, { successKey: 'mes.plan.confirmed', reload: () => load() })

const remove = useAction(deleteInspection, { successKey: 'common.msg.deleteSuccess', reload: () => load() })

// ---------------------------------------------------------------- 详情
const detailOpen = ref(false)
const detail = ref()
async function openDetail(record) {
  // 列表行已有关联的名称，详情只取逐项结果和不良明细
  const d = await getInspection(record.id)
  detail.value = { ...record, items: d.items, defects: d.defects }
  detailOpen.value = true
}
</script>

<style scoped>
.defects {
  margin-top: 16px;
}
.defect-row {
  display: flex;
  gap: 8px;
  margin-bottom: 8px;
}
.defect-type {
  width: 220px;
}
.defect-qty {
  width: 130px;
}
.defect-tag {
  margin-right: 12px;
}
.section-title {
  margin: 16px 0 8px;
  font-weight: 600;
}
.filter {
  width: 140px;
}
.filter-wide {
  width: 240px;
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
.danger {
  color: var(--status-critical);
}
.switch-link {
  margin-left: 12px;
}
.judge {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-top: 12px;
}
.measured {
  display: inline-block;
  margin-right: 8px;
  font-variant-numeric: tabular-nums;
}
</style>
