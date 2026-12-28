<template>
  <view>
    <l-scan-input :placeholder="t('mes.task.scanPh')" @scan="onScan" />
    <l-segmented v-model="tab" :options="tabs" @change="paged.refresh()" />
    <view v-if="keyword" class="task__filter">
      <text>{{ keyword }}</text>
      <text class="task__clear" @click="clear">{{ t('common.clear') }}</text>
    </view>
    <view v-for="d in paged.list" :key="d.id" class="l-item" @click="open(d)">
      <view class="l-item__head">
        <text class="l-item__title">{{ d.opSeq }} {{ d.opName }}</text>
        <l-tag v-if="d.overdue" :text="t('mes.task.overdue')" color="red" />
        <l-tag v-else-if="!d.userId" :text="t('mes.task.team')" color="blue" />
      </view>
      <view v-if="tab === 'pending'" class="l-item__desc task__remain">{{ t('mes.task.remaining', { n: qty(d.remainingQty), unit: d.unit || '' }) }}</view>
      <view class="l-item__desc">{{ d.woNo }} · {{ d.materialCode }} {{ d.materialName }}{{ d.spec ? ` ${d.spec}` : '' }}</view>
      <view class="l-item__desc">{{ t('mes.task.progress', { good: qty(d.goodQty), scrap: qty(d.scrapQty), qty: qty(d.qty) }) }}</view>
      <view class="l-item__desc">{{ [d.planDate && t('mes.task.planDate', { d: d.planDate }), d.shiftName, d.workCenterName, d.equipmentName, d.remark].filter(Boolean).join(' · ') }}</view>
    </view>
    <l-empty v-if="paged.loaded && !paged.list.length" />
    <l-load-more v-else-if="paged.list.length" :status="paged.status" />
  </view>
</template>

<script setup>
import { computed, ref } from 'vue'
import { onPullDownRefresh, onReachBottom, onShow } from '@dcloudio/uni-app'
import { useI18n } from '@/locales'
import { pageMyTask } from '@/api/mes'
import { usePaged } from '@/composables/usePaged'
import { useTitle } from '@/composables/useTitle'
import { hasPerm } from '@/store/user'
import { qty } from '@/utils/format'

/** 我的任务：派给本人或本人班组的工序任务。扫流转卡（工单号）时只有一个任务直接进入报工 */
const { t } = useI18n()
useTitle('mes.entry.task')
const tab = ref('pending')
const keyword = ref('')
const tabs = computed(() => [{ value: 'pending', label: t('mes.task.pending') }, { value: 'done', label: t('mes.task.done') }])
const paged = usePaged((p) => pageMyTask({ ...p, done: tab.value === 'done', keyword: keyword.value || undefined }))

// 报工后返回时刷新
onShow(() => paged.refresh())
onPullDownRefresh(() => paged.refresh())
onReachBottom(() => paged.more())

async function onScan(code) {
  tab.value = 'pending'
  const rows = (await pageMyTask({ done: false, keyword: code, current: 1, size: 20 })).records || []
  if (rows.length === 1) return open(rows[0])
  if (!rows.length) {
    // 没有派工也可以报工：有工单报工权限时转到按工单报工
    if (!hasPerm('mes:wo:report') || !hasPerm('mes:wo:list')) return uni.showToast({ title: t('mes.task.noTaskOfWo'), icon: 'none' })
    uni.showModal({
      title: t('common.tip'), content: t('mes.task.goReport'), confirmText: t('common.ok'), cancelText: t('common.cancel'),
      success: (r) => r.confirm && uni.navigateTo({ url: `/pkg-wms/report/index?woNo=${encodeURIComponent(code)}` })
    })
    return
  }
  keyword.value = code
  paged.refresh()
}

function clear() {
  keyword.value = ''
  paged.refresh()
}

function open(d) {
  if (tab.value === 'pending') uni.navigateTo({ url: `/pkg-mes/task/report?id=${d.id}` })
}
</script>

<style lang="scss">
.task {
  &__filter {
    display: flex;
    justify-content: space-between;
    margin: 16rpx 32rpx 0;
    font-size: 26rpx;
    color: $l-text-2;
  }
  &__clear {
    color: $l-primary;
  }
  &__remain {
    font-size: 30rpx;
    color: $l-text;
  }
}
</style>
