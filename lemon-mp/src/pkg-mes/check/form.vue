<template>
  <view v-if="form">
    <view class="ck__head">
      <view>
        <view class="ck__name">{{ form.name }}</view>
        <view class="l-muted ck__code">{{ [form.code, form.location].filter(Boolean).join(' · ') }}</view>
      </view>
      <text class="ck__all" @click="allNormal">{{ t('mes.check.allNormal') }}</text>
    </view>
    <view v-for="i in form.items" :key="i.id" class="l-item">
      <view class="ck__item">{{ i.seq }}. {{ i.name }}</view>
      <view v-if="standard(i)" class="l-item__desc">{{ standard(i) }}</view>
      <view v-if="i.method === CheckMethod.NUMBER" class="ck__num" :class="{ 'ck__num--bad': bad(i) }">
        <input v-model="values[i.id].value" type="digit" :placeholder="t('mes.check.value')" placeholder-class="l-placeholder" class="ck__input" />
        <text>{{ i.unit || '' }}</text>
      </view>
      <view v-else class="ck__btns">
        <view class="ck__btn" :class="{ 'ck__btn--ok': values[i.id].abnormal === false }" @click="values[i.id].abnormal = false">{{ t('mes.check.normal') }}</view>
        <view class="ck__btn" :class="{ 'ck__btn--bad': values[i.id].abnormal === true }" @click="values[i.id].abnormal = true">{{ t('mes.check.abnormal') }}</view>
      </view>
      <input v-if="bad(i)" v-model="values[i.id].remark" maxlength="255" class="ck__note" :placeholder="t('mes.check.notePh')" placeholder-class="l-placeholder" />
    </view>
    <view v-if="badCount" class="ck__repair">
      <text>{{ t('mes.check.repair', { n: badCount }) }}</text>
      <switch :checked="repair" color="#1677ff" @change="(e) => (repair = e.detail.value)" />
    </view>
    <PhotoPanel ref="photoRef" biz-type="mes_equipment_check" editable />
    <view class="l-footer-space" />
    <view class="l-footer">
      <button class="l-btn" :loading="saving" :disabled="saving" @click="submit">{{ t('mes.check.submit') }}</button>
    </view>
  </view>
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import { useI18n } from '@/locales'
import { CheckMethod } from '@web/constants/enums'
import { checkForm, submitCheck } from '@/api/mes'
import { useTitle } from '@/composables/useTitle'
import PhotoPanel from '../components/PhotoPanel.vue'

/** 点检录入：逐项填写，数值超出范围自动判为异常；有异常时默认报修，可拍照 */
const { t } = useI18n()
useTitle('mes.check.title')
const form = ref(null)
const values = reactive({})
const repair = ref(true)
const saving = ref(false)
const photoRef = ref()

onLoad(async (q) => {
  const d = await checkForm(q.equipmentId ? { equipmentId: q.equipmentId } : { code: decodeURIComponent(q.code || '') }).catch(() => null)
  // 没有找到设备或没有设置点检项目：提示后返回
  if (!d) return setTimeout(() => uni.navigateBack(), 1500)
  d.items.forEach((i) => (values[i.id] = { abnormal: null, value: '', remark: '' }))
  form.value = d
})

const num = (v) => (v === '' || v === null || v === undefined || !Number.isFinite(Number(v)) ? null : Number(v))
function bad(i) {
  if (i.method !== CheckMethod.NUMBER) return values[i.id].abnormal === true
  const v = num(values[i.id].value)
  return v !== null && ((i.lowerLimit != null && v < Number(i.lowerLimit)) || (i.upperLimit != null && v > Number(i.upperLimit)))
}
const badCount = computed(() => (form.value?.items || []).filter(bad).length)
function standard(i) {
  if (i.method !== CheckMethod.NUMBER) return i.standard || ''
  const unit = i.unit ? ` ${i.unit}` : ''
  const [lo, hi] = [i.lowerLimit, i.upperLimit].map((v) => (v == null ? '' : String(Number(v))))
  const range = lo && hi ? `${lo} ~ ${hi}${unit}` : lo ? t('mes.check.atLeast', { v: lo + unit }) : t('mes.check.atMost', { v: hi + unit })
  return [range, i.standard].filter(Boolean).join(' · ')
}

function allNormal() {
  form.value.items.forEach((i) => {
    if (i.method === CheckMethod.JUDGE && values[i.id].abnormal === null) values[i.id].abnormal = false
  })
}

async function submit() {
  const missing = form.value.items.find((i) => (i.method === CheckMethod.NUMBER ? num(values[i.id].value) === null : values[i.id].abnormal === null))
  if (missing) return uni.showToast({ title: t('mes.check.fillItem', { name: missing.name }), icon: 'none' })
  saving.value = true
  let id
  try {
    id = await submitCheck({
      equipmentId: form.value.equipmentId,
      repair: badCount.value > 0 && repair.value,
      items: form.value.items.map((i) => ({ itemId: i.id, abnormal: values[i.id].abnormal, value: num(values[i.id].value), remark: values[i.id].remark.trim() || null }))
    })
  } catch {
    saving.value = false
    return
  }
  // 点检已保存；照片上传失败时不再重复提交，可在电脑端补传
  await photoRef.value?.flush(id)
  uni.showToast({ title: t('mes.check.submitted'), icon: 'success' })
  setTimeout(() => uni.navigateBack(), 900)
}
</script>

<style lang="scss">
.ck {
  &__head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 32rpx 32rpx 0;
  }
  &__name {
    font-size: 36rpx;
    font-weight: 600;
  }
  &__code {
    margin-top: 4rpx;
    font-size: 26rpx;
  }
  &__all {
    font-size: 28rpx;
    color: $l-primary;
  }
  &__item {
    font-size: 30rpx;
    font-weight: 500;
  }
  &__btns {
    display: flex;
    gap: 24rpx;
    margin-top: 20rpx;
  }
  &__btn {
    flex: 1;
    line-height: 76rpx;
    text-align: center;
    font-size: 28rpx;
    border: 1rpx solid $l-border;
    border-radius: $l-radius;
    &--ok {
      color: #fff;
      background: #52c41a;
      border-color: #52c41a;
    }
    &--bad {
      color: #fff;
      background: $l-danger;
      border-color: $l-danger;
    }
  }
  &__num {
    display: flex;
    align-items: center;
    margin-top: 20rpx;
    padding: 0 24rpx;
    border: 1rpx solid $l-border;
    border-radius: $l-radius;
    &--bad {
      color: $l-danger;
      border-color: $l-danger;
    }
  }
  &__input {
    flex: 1;
    height: 76rpx;
    font-size: 30rpx;
  }
  &__note {
    height: 76rpx;
    margin-top: 16rpx;
    font-size: 28rpx;
    border-bottom: 1rpx solid $l-border;
  }
  &__repair {
    display: flex;
    align-items: center;
    justify-content: space-between;
    margin: 24rpx 32rpx;
    font-size: 28rpx;
  }
}
</style>
