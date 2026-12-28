<template>
  <view>
    <l-scan-input :placeholder="t('mes.check.scanPh')" @scan="onScan" />
    <l-segmented v-model="tab" :options="tabs" />
    <view v-for="e in shown" :key="e.equipmentId" class="l-item" @click="open(e.equipmentId)">
      <view class="l-item__head">
        <text class="l-item__title">{{ e.name }}</text>
        <l-tag v-if="e.checkId" :text="dictText(dict.mes_check_result, e.result)" :color="dictColor(dict.mes_check_result, e.result)" />
        <l-tag v-else-if="e.required" :text="t('mes.check.required')" color="orange" />
        <l-tag v-else :text="t('mes.check.notRequired')" />
      </view>
      <view class="l-item__desc">{{ [e.code, e.workCenterName, e.location].filter(Boolean).join(' · ') }}</view>
      <view class="l-item__desc">{{ t('mes.check.items', { n: e.itemCount }) }}{{ e.checkId ? ` · ${e.checkByName || ''} ${(e.checkTime || '').slice(11, 16)}` : '' }}</view>
    </view>
    <l-empty v-if="loaded && !shown.length" />
  </view>
</template>

<script setup>
import { computed, ref } from 'vue'
import { onPullDownRefresh, onShow } from '@dcloudio/uni-app'
import { useI18n } from '@/locales'
import { todayChecks } from '@/api/mes'
import { useTitle } from '@/composables/useTitle'
import { vibrate } from '@/composables/useAction'
import { dictColor, dictText, useDict } from '@/store/dict'

/** 设备点检：今天需要点检的设备排在前面，扫设备标签（设备编码）直接进入点检 */
const { t } = useI18n()
useTitle('mes.entry.check')
const dict = useDict('mes_check_result')
const rows = ref([])
const loaded = ref(false)
const tab = ref('pending')
const pending = computed(() => rows.value.filter((r) => !r.checkId).sort((a, b) => Number(b.required) - Number(a.required)))
const done = computed(() => rows.value.filter((r) => r.checkId))
const shown = computed(() => (tab.value === 'pending' ? pending.value : done.value))
const tabs = computed(() => [
  { value: 'pending', label: t('mes.check.pending'), badge: pending.value.filter((r) => r.required).length },
  { value: 'done', label: t('mes.check.done') }
])

async function load() {
  rows.value = (await todayChecks().catch(() => null)) || []
  loaded.value = true
  uni.stopPullDownRefresh()
}
onShow(load)
onPullDownRefresh(load)

function open(id) {
  uni.navigateTo({ url: `/pkg-mes/check/form?equipmentId=${id}` })
}

/** 扫码：编码一致的直接进入，按名称输入时只有一台也直接进入；没有设置点检项目的由后端提示 */
function onScan(code) {
  const kw = code.toLowerCase()
  const hits = rows.value.filter((r) => r.code.toLowerCase() === kw)
  const list = hits.length ? hits : rows.value.filter((r) => `${r.code} ${r.name}`.toLowerCase().includes(kw))
  if (list.length === 1) {
    vibrate(true)
    return open(list[0].equipmentId)
  }
  uni.navigateTo({ url: `/pkg-mes/check/form?code=${encodeURIComponent(code)}` })
}
</script>
