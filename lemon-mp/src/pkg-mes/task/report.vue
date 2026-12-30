<template>
  <view v-if="task">
    <l-card>
      <view class="tr__title">{{ task.opSeq }} {{ task.opName }}</view>
      <view class="tr__sub">{{ task.woNo }} · {{ task.materialCode }} {{ task.materialName }}{{ task.spec ? ` ${task.spec}` : '' }}</view>
      <view class="tr__sub">{{ t('mes.task.progress', { good: qty(task.goodQty), scrap: qty(task.scrapQty), qty: qty(task.qty) }) }}</view>
      <view class="tr__sub">{{ t('mes.task.canReport', { n: qty(task.reportableQty) }) }}</view>
      <view v-if="task.remark" class="tr__sub">{{ task.remark }}</view>
      <view v-if="task.firstArticlePending" class="tr__warn">{{ t('wms.report.firstArticlePending') }}</view>
      <view v-else-if="!Number(task.reportableQty)" class="tr__warn">{{ t('mes.task.waiting') }}</view>
    </l-card>
    <l-card>
      <l-field :label="t('wms.report.goodQty')" required>
        <input v-model="form.goodQty" class="l-input" type="digit" :placeholder="t('common.pleaseInput')" placeholder-class="l-placeholder" />
      </l-field>
      <l-field :label="t('wms.report.scrapQty')">
        <input v-model="form.scrapQty" class="l-input" type="digit" :placeholder="t('common.pleaseInput')" placeholder-class="l-placeholder" />
      </l-field>
      <l-field :label="t('wms.report.hours')" required>
        <input v-model="form.hours" class="l-input" type="digit" :placeholder="t('common.pleaseInput')" placeholder-class="l-placeholder" />
      </l-field>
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
      <l-field v-if="equipments.length > 1" :label="t('wms.report.equipment')">
        <picker :range="equipments" range-key="label" :value="eqIndex" @change="(e) => (form.equipmentId = equipments[e.detail.value].id)">
          <view class="l-input" :class="{ 'l-placeholder': !form.equipmentId }">{{ equipments[eqIndex].label }}</view>
        </picker>
      </l-field>
      <l-field v-if="(task.molds || []).length" :label="t('wms.report.mold')">
        <picker :range="molds" range-key="label" :value="moldIndex" @change="(e) => (form.moldId = molds[e.detail.value].id)">
          <view class="l-input" :class="{ 'l-placeholder': !form.moldId }">{{ molds[moldIndex].label }}</view>
        </picker>
      </l-field>
      <l-field :label="t('common.remark')">
        <input v-model="form.remark" class="l-input" maxlength="255" :placeholder="t('common.pleaseInput')" placeholder-class="l-placeholder" />
      </l-field>
    </l-card>
    <view class="l-footer-space" />
    <view class="l-footer">
      <button class="l-btn" :loading="saving" :disabled="saving" @click="submit">{{ t('wms.report.submit') }}</button>
    </view>
  </view>
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import { useI18n } from '@/locales'
import { currentShift, equipmentOptions, getMyTask, reportMyTask } from '@/api/mes'
import { runAction } from '@/composables/useAction'
import { useTitle } from '@/composables/useTitle'
import { qty, today } from '@/utils/format'

/** 从任务报工：数量带出未完成的部分（不超过工序现在可报工的数量），工时按标准工时，操作员为本人 */
const { t } = useI18n()
useTitle('mes.task.reportTitle')
const task = ref(null)
const saving = ref(false)
/** 不指定 + 派工的设备 + 工作中心的设备 */
const equipments = ref([])
const form = reactive({ reportDate: today(), goodQty: '', scrapQty: '0', hours: '', equipmentId: null, moldId: null, shiftId: null, remark: '' })
/** 工作中心的班次，不分班次时为空 */
const shifts = ref([])
const shiftIndex = computed(() => Math.max(0, shifts.value.findIndex((s) => s.id === form.shiftId)))
const eqIndex = computed(() => Math.max(0, equipments.value.findIndex((e) => e.id === form.equipmentId)))
const molds = computed(() => [
  { id: null, label: t('wms.report.notUsed') },
  ...(task.value?.molds || []).map((m) => ({ id: m.id, label: t('wms.report.moldOption', { code: m.code, name: m.name, n: m.cavities }) }))
])
const moldIndex = computed(() => Math.max(0, molds.value.findIndex((m) => m.id === form.moldId)))

onLoad(async (q) => {
  const d = await getMyTask(q.id)
  const n = Math.min(Number(d.remainingQty), Number(d.reportableQty || 0))
  Object.assign(form, {
    goodQty: String(n), hours: String(Math.round(Number(d.stdHours || 0) * n * 100) / 100), equipmentId: d.equipmentId || null,
    moldId: d.molds?.length === 1 ? d.molds[0].id : null
  })
  // 默认派工的班次或当前班次；夜班过了零点报工仍算前一天
  const shift = await currentShift({ workCenterId: d.workCenterId || undefined, shiftId: d.shiftId || undefined }).catch(() => null)
  if (shift?.shifts?.length) {
    shifts.value = shift.shifts
    Object.assign(form, { shiftId: shift.shiftId, reportDate: shift.date })
  }
  task.value = d
  const rows = d.workCenterId ? (await equipmentOptions({ workCenterId: d.workCenterId, size: 50 }).catch(() => [])) || [] : []
  const own = d.equipmentId && !rows.some((e) => e.id === d.equipmentId) ? [{ id: d.equipmentId, label: d.equipmentName }] : []
  equipments.value = [{ id: null, label: t('wms.report.notSpecified') }, ...own, ...rows.map((e) => ({ id: e.id, label: `${e.code} ${e.name}` }))]
})

const num = (v) => (v === '' || v === null || v === undefined ? null : Number(v))
const toast = (title) => uni.showToast({ title, icon: 'none' })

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
      () => reportMyTask(task.value.id, { reportDate: form.reportDate, goodQty, scrapQty, hours, remark: form.remark || null, equipmentId: form.equipmentId, moldId: form.moldId, shiftId: form.shiftId }),
      { success: t('wms.report.done'), then: () => setTimeout(() => uni.navigateBack(), 800) }
    )
  } finally {
    saving.value = false
  }
}
</script>

<style lang="scss">
.tr {
  &__title {
    font-size: 32rpx;
    font-weight: 600;
  }
  &__sub {
    margin-top: 8rpx;
    font-size: 26rpx;
    color: $l-text-2;
  }
  &__warn {
    margin-top: 8rpx;
    font-size: 26rpx;
    color: $l-warning;
  }
}
</style>
