<template>
  <view>
    <!-- 选择工单 -->
    <block v-if="!wo">
      <l-scan-input :placeholder="t('wms.report.scanWo')" @scan="searchWo" />
      <view v-for="w in workOrders" :key="w.id" class="m-card" @click="selectWo(w.id)">
        <view class="m-row">
          <text class="m-title">{{ w.woNo }}</text>
          <l-tag :text="dictText(dict.mes_wo_status, w.status)" :color="dictColor(dict.mes_wo_status, w.status)" />
        </view>
        <view class="m-sub">{{ w.materialCode }} {{ w.materialName }}{{ w.spec ? ` · ${w.spec}` : '' }}</view>
        <view class="m-row m-sub">
          <text>{{ t('wms.report.planQty', { n: qty(w.qty), unit: w.unit || '' }) }}</text>
          <text>{{ w.planStart || '' }}{{ w.planEnd ? ` ~ ${w.planEnd}` : '' }}</text>
        </view>
      </view>
      <l-empty v-if="loaded && !workOrders.length" :text="t('wms.report.noWo')" />
    </block>

    <!-- 工序 -->
    <block v-else-if="!op">
      <view class="m-card">
        <view class="m-row">
          <text class="m-title">{{ wo.woNo }}</text>
          <text class="m-link" @click="backToList">{{ t('wms.report.changeWo') }}</text>
        </view>
        <view class="m-sub">{{ wo.materialCode }} {{ wo.materialName }}{{ wo.spec ? ` · ${wo.spec}` : '' }}</view>
        <view class="m-sub">{{ t('wms.report.planQty', { n: qty(wo.qty), unit: wo.unit || '' }) }}</view>
      </view>
      <view class="report__hint">{{ t('wms.report.selectOp') }}</view>
      <view v-for="o in wo.ops || []" :key="o.id" class="m-card" @click="openOp(o)">
        <view class="m-row">
          <text class="m-title">{{ o.seq }} {{ o.name }}</text>
          <l-tag v-if="o.firstArticle === 1" :text="t('wms.report.firstArticle')" color="orange" />
        </view>
        <view class="m-sub">{{ o.workCenterName || '' }}</view>
        <view class="m-row m-sub">
          <text :class="Number(o.goodQty) >= Number(wo.qty) ? 'qty-done' : ''">
            {{ t('wms.report.opProgress', { good: qty(o.goodQty), scrap: qty(o.scrapQty), total: qty(wo.qty) }) }}
          </text>
          <text>{{ t('wms.report.opHours', { n: qty(o.hours) }) }}</text>
        </view>
      </view>
      <l-empty v-if="!(wo.ops || []).length" :text="t('wms.report.noOps')" />
    </block>

    <!-- 报工 -->
    <block v-else>
      <view class="m-card">
        <view class="m-row">
          <text class="m-title">{{ wo.woNo }} · {{ op.seq }} {{ op.name }}</text>
          <text class="m-link" @click="op = null">{{ t('wms.report.changeOp') }}</text>
        </view>
        <view class="m-sub">{{ wo.materialCode }} {{ wo.materialName }}</view>
        <view class="m-sub">{{ t('wms.report.opProgress', { good: qty(op.goodQty), scrap: qty(op.scrapQty), total: qty(wo.qty) }) }}</view>
        <view v-if="op.firstArticlePending" class="m-sub report__warn">{{ t('wms.report.firstArticlePending') }}</view>
      </view>
      <l-card>
        <l-field v-if="shifts.length" :label="t('wms.report.shift')">
          <picker :range="shifts" range-key="name" :value="shiftIndex" @change="(e) => (form.shiftId = shifts[e.detail.value].id)">
            <view class="l-input">{{ shifts[shiftIndex].name }}</view>
          </picker>
        </l-field>
        <l-field :label="t('wms.report.reportDate')" required>
          <picker mode="date" :value="form.reportDate" @change="(e) => (form.reportDate = e.detail.value)">
            <view class="l-input">{{ form.reportDate }}</view>
          </picker>
        </l-field>
        <l-field :label="t('wms.report.goodQty')" required>
          <input v-model="form.goodQty" class="l-input" type="digit" :placeholder="t('common.pleaseInput')" placeholder-class="l-placeholder" />
        </l-field>
        <l-field :label="t('wms.report.scrapQty')">
          <input v-model="form.scrapQty" class="l-input" type="digit" :placeholder="t('common.pleaseInput')" placeholder-class="l-placeholder" />
        </l-field>
        <l-field :label="t('wms.report.hours')" required>
          <input v-model="form.hours" class="l-input" type="digit" :placeholder="t('common.pleaseInput')" placeholder-class="l-placeholder" />
        </l-field>
        <l-field :label="t('wms.report.equipment')">
          <view class="l-input" :class="{ 'l-placeholder': !equipment }" @click="eqOpen = true">
            {{ equipment ? `${equipment.code} ${equipment.name}` : t('wms.report.notSpecified') }}
          </view>
        </l-field>
        <l-field v-if="molds.length" :label="t('wms.report.mold')">
          <picker :range="moldRange" range-key="label" :value="moldIndex" @change="(e) => (form.moldId = moldRange[e.detail.value].id)">
            <view class="l-input" :class="{ 'l-placeholder': !form.moldId }">{{ moldRange[moldIndex].label }}</view>
          </picker>
          <view v-if="shotsHint" class="report__extra">{{ shotsHint }}</view>
        </l-field>
        <l-field :label="t('common.remark')">
          <input v-model="form.remark" class="l-input" maxlength="255" :placeholder="t('common.pleaseInput')" placeholder-class="l-placeholder" />
        </l-field>
      </l-card>
      <view class="report__extra report__self">{{ t('wms.report.operatorSelf') }}</view>
      <view class="l-footer-space" />
      <view class="l-footer">
        <button class="l-btn" :loading="saving" :disabled="saving" @click="submit">{{ t('wms.report.submit') }}</button>
      </view>
    </block>
    <SearchSheet
      :open="eqOpen"
      :title="t('wms.report.equipment')"
      :items="eqItems"
      :loading="eqLoading"
      :has-more="eqHasMore"
      :empty-option="t('wms.report.notSpecified')"
      @search="searchEquipment"
      @more="searchEquipment(eqKeyword, true)"
      @select="selectEquipment"
      @close="eqOpen = false"
    />
  </view>
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import { useI18n } from '@/locales'
import { WorkOrderStatus } from '@web/constants/enums'
import { currentShift, equipmentOptions, getWorkOrder, moldsOfWo, pageWorkOrder, reportWorkOrder } from '@/api/mes'
import { useTitle } from '@/composables/useTitle'
import SearchSheet from '../components/SearchSheet.vue'
import { runAction } from '@/composables/useAction'
import { dictColor, dictText, useDict } from '@/store/dict'
import { qty, today } from '@/utils/format'

/**
 * 生产报工：扫描或输入工单号（或在已下达、生产中的工单中选择）→ 选择工序 → 填写合格数、报废数、工时（默认按剩余数量和标准工时），
 * 可选设备、模具。首件检验、超报等由后端校验并提示
 */
const { t } = useI18n()
useTitle('wms.entry.report')
const dict = useDict('mes_wo_status')
const REPORTABLE = [WorkOrderStatus.RELEASED, WorkOrderStatus.STARTED]
const loaded = ref(false)
const workOrders = ref([])
const wo = ref(null)
const op = ref(null)
const molds = ref([])
const saving = ref(false)
const form = reactive({ reportDate: today(), goodQty: '', scrapQty: '', hours: '', equipmentId: null, moldId: null, shiftId: null, remark: '' })
/** 工作中心的班次，不分班次时为空 */
const shifts = ref([])
const shiftIndex = computed(() => Math.max(0, shifts.value.findIndex((s) => s.id === form.shiftId)))

// ---------------------------------------------------------------- 设备：远程搜索，工序所在工作中心的设备排在前面
const EQ_PAGE_SIZE = 20
/** 工序所在工作中心的设备（只有一台时默认选中） */
const sameCenter = ref([])
/** 所选设备 { id, code, name } */
const equipment = ref(null)
const eqOpen = ref(false)
const eqItems = ref([])
const eqLoading = ref(false)
const eqHasMore = ref(false)
const eqKeyword = ref('')
let eqPage = 1
let eqSeq = 0
const eqItem = (e) => ({ id: e.id, title: `${e.code} ${e.name}`, raw: e })

/** 按关键字分页查询设备，more 为加载下一页；没有关键字时工作中心的设备排在最前 */
async function searchEquipment(keyword, more = false) {
  const seq = ++eqSeq
  const page = more ? eqPage + 1 : 1
  if (!more) eqKeyword.value = keyword
  eqLoading.value = true
  try {
    const rows = (await equipmentOptions({ keyword: keyword || undefined, current: page, size: EQ_PAGE_SIZE }).catch(() => [])) || []
    if (seq !== eqSeq) return
    eqPage = page
    const base = more ? eqItems.value : keyword ? [] : sameCenter.value.map(eqItem)
    eqItems.value = [...base, ...rows.filter((e) => !base.some((x) => x.id === e.id)).map(eqItem)]
    eqHasMore.value = rows.length >= EQ_PAGE_SIZE
  } finally {
    if (seq === eqSeq) eqLoading.value = false
  }
}

function selectEquipment(item) {
  equipment.value = item?.raw || null
  form.equipmentId = item?.id || null
  eqOpen.value = false
}
const moldRange = computed(() => [
  { id: null, label: t('wms.report.notUsed') },
  ...molds.value.map((m) => ({ id: m.id, label: t('wms.report.moldOption', { code: m.code, name: m.name, n: m.cavities }) }))
])
const moldIndex = computed(() => Math.max(0, moldRange.value.findIndex((m) => m.id === (form.moldId || null))))
const shotsHint = computed(() => {
  const m = molds.value.find((x) => x.id === form.moldId)
  if (!m || !m.cavities) return ''
  const shots = Math.ceil((Number(form.goodQty || 0) + Number(form.scrapQty || 0)) / m.cavities)
  const used = Number(m.usedCount || 0) + shots
  return m.designLife ? t('wms.report.shotsHintLife', { shots, used, life: m.designLife }) : t('wms.report.shotsHint', { shots, used })
})

// ?woNo= 从「我的任务」扫流转卡转来
onLoad((q) => searchWo(q?.woNo ? decodeURIComponent(q.woNo) : undefined))

/** 已下达、生产中的工单；扫描工单号时只有一个结果直接进入 */
async function searchWo(woNo) {
  try {
    const lists = await Promise.all(REPORTABLE.map((status) => pageWorkOrder({ woNo: woNo || undefined, status, current: 1, size: 50 })))
    workOrders.value = lists.flatMap((r) => r.records || []).sort((a, b) => String(a.planStart || '').localeCompare(String(b.planStart || '')))
    // 工单号按包含查询，完全一致的优先
    const hit = woNo && (workOrders.value.find((w) => w.woNo === woNo) || (workOrders.value.length === 1 ? workOrders.value[0] : null))
    if (hit) selectWo(hit.id)
    else if (woNo && !workOrders.value.length) uni.showToast({ title: t('wms.report.woNotFound', { no: woNo }), icon: 'none' })
  } finally {
    loaded.value = true
  }
}

async function selectWo(id) {
  const [detail, ms] = await Promise.all([getWorkOrder(id), moldsOfWo(id).catch(() => [])])
  wo.value = detail
  molds.value = ms || []
  op.value = null
}

function backToList() {
  wo.value = null
  searchWo()
}

async function openOp(o) {
  op.value = o
  // 默认合格数为还可报工的数量（后端按上道工序累计合格数 − 本工序已报合格和报废计算，首件检验合格前累计不超过 1 件，与报工校验一致）
  const remaining = Number(o.reportableQty ?? Math.max(Number(wo.value.qty) - Number(o.goodQty || 0) - Number(o.scrapQty || 0), 0))
  const hours = Math.round(Number(o.stdHours || 0) * remaining * 100) / 100
  Object.assign(form, {
    reportDate: today(), goodQty: String(remaining), scrapQty: '0', hours: String(hours), remark: '', equipmentId: null,
    moldId: molds.value.length === 1 ? molds.value[0].id : null
  })
  equipment.value = null
  // 默认班次和日期：夜班过了零点报工仍算前一天
  shifts.value = []
  form.shiftId = null
  const shift = await currentShift({ workCenterId: o.workCenterId || undefined }).catch(() => null)
  if (op.value !== o) return
  if (shift?.shifts?.length) {
    shifts.value = shift.shifts
    Object.assign(form, { shiftId: shift.shiftId, reportDate: shift.date })
  }
  // 默认设备：模具所在的设备，否则工作中心只有一台设备时选中它
  const eqs = o.workCenterId ? (await equipmentOptions({ workCenterId: o.workCenterId, size: 50 }).catch(() => [])) || [] : []
  if (op.value !== o) return
  sameCenter.value = eqs
  const moldEq = molds.value[0]?.equipmentId
  let preset = moldEq ? eqs.find((e) => e.id === moldEq) : eqs.length === 1 ? eqs[0] : null
  if (moldEq && !preset) preset = ((await equipmentOptions({ ids: moldEq }).catch(() => [])) || [])[0] || null
  if (op.value === o && preset && !form.equipmentId) selectEquipment(eqItem(preset))
}

const num = (v) => (v === '' || v === null || v === undefined ? null : Number(v))

async function submit() {
  const goodQty = num(form.goodQty)
  const scrapQty = num(form.scrapQty) ?? 0
  const hours = num(form.hours)
  if (goodQty === null || !Number.isFinite(goodQty) || goodQty < 0) return toast(t('wms.report.goodQtyRequired'))
  if (!Number.isFinite(scrapQty) || scrapQty < 0) return toast(t('wms.report.scrapQtyInvalid'))
  if (hours === null || !Number.isFinite(hours) || hours < 0) return toast(t('wms.report.hoursRequired'))
  saving.value = true
  try {
    await runAction(
      () =>
        reportWorkOrder(wo.value.id, {
          opId: op.value.id, reportDate: form.reportDate, goodQty, scrapQty, hours, remark: form.remark || null,
          operatorId: null, equipmentId: form.equipmentId || null, moldId: form.moldId || null, shiftId: form.shiftId
        }),
      { success: t('wms.report.done'), then: () => selectWo(wo.value.id) }
    )
  } finally {
    saving.value = false
  }
}

function toast(title) {
  uni.showToast({ title, icon: 'none' })
}
</script>

<style lang="scss">
@import '../mobile.scss';

.report {
  &__hint {
    margin: 24rpx 24rpx 0;
    font-size: 26rpx;
    color: $l-text-3;
  }
  &__extra {
    margin-top: 8rpx;
    font-size: 24rpx;
    color: $l-text-3;
  }
  &__self {
    margin: 0 32rpx;
  }
  &__warn {
    color: $l-warning;
  }
}
</style>
