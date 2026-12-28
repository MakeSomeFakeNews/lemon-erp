<template>
  <l-card v-if="editable || photos.length || files.length">
    <view class="pp__title">{{ t('mes.photo.title', { n: photos.length + pending.length }) }}</view>
    <view class="pp__list">
      <view v-for="(p, i) in photos" :key="p.id" class="pp__item">
        <image :src="p.path" class="pp__img" mode="aspectFill" @click="preview(i)" />
      </view>
      <view v-for="(p, i) in pending" :key="p" class="pp__item">
        <image :src="p" class="pp__img" mode="aspectFill" @click="preview(photos.length + i)" />
        <text class="pp__del" @click="pending.splice(i, 1)">×</text>
      </view>
      <view v-if="editable" class="pp__item pp__add" @click="add">
        <text class="pp__plus">+</text>
        <text>{{ t('mes.photo.take') }}</text>
      </view>
    </view>
    <view v-for="f in files" :key="f.id" class="pp__file" @click="openAttachmentFile(f)">{{ f.fileName }}</view>
  </l-card>
</template>

<script setup>
import { ref, watch } from 'vue'
import { useI18n } from '@/locales'
import { upload } from '@/utils/request'
import { downloadAttachment, isImageAttachment, listAttachments, openAttachmentFile } from '@/utils/attachment'

/**
 * 质量单据的现场照片（业务附件）：可拍照或从相册选择，点击预览。单据已保存（有 bizId）时选择后立即上传；
 * 新建时先暂存在页面中，保存单据后调用 flush(id) 上传。删除已上传的照片在电脑端进行
 */
const props = defineProps({
  /** mes_inspection / qms_ncr */
  bizType: { type: String, required: true },
  bizId: { type: [Number, String], default: null },
  editable: Boolean
})
const { t } = useI18n()
const MAX_ONCE = 9
const photos = ref([])
const files = ref([])
const pending = ref([])

async function load() {
  const list = props.bizId ? (await listAttachments(props.bizType, props.bizId, true).catch(() => null)) || [] : []
  files.value = list.filter((a) => !isImageAttachment(a))
  const images = await Promise.all(list.filter(isImageAttachment).map(async (a) => ({ id: a.id, path: await downloadAttachment(a.id) })))
  photos.value = images.filter((p) => p.path)
}
watch(() => props.bizId, load, { immediate: true })

function add() {
  uni.chooseImage({
    count: MAX_ONCE,
    sizeType: ['compressed'],
    sourceType: ['camera', 'album'],
    success: async (r) => {
      pending.value = pending.value.concat(r.tempFilePaths || [])
      if (props.bizId) await flush(props.bizId)
    }
  })
}

/** 上传暂存的照片，失败的保留在页面中可重新上传，返回失败张数 */
async function flush(id) {
  const paths = pending.value
  if (!paths.length) return 0
  const failed = []
  for (let i = 0; i < paths.length; i++) {
    uni.showLoading({ title: t('mes.photo.uploading', { i: i + 1, n: paths.length }), mask: true })
    try {
      await upload('/system/attachment', paths[i], { bizType: props.bizType, bizId: id })
    } catch {
      failed.push(paths[i])
    }
  }
  uni.hideLoading()
  pending.value = failed
  if (failed.length) uni.showToast({ title: t('mes.photo.failed', { n: failed.length }), icon: 'none', duration: 2500 })
  if (props.bizId) await load()
  return failed.length
}

function preview(i) {
  const urls = photos.value.map((p) => p.path).concat(pending.value)
  uni.previewImage({ urls, current: urls[i] })
}

defineExpose({ flush })
</script>

<style lang="scss">
.pp {
  &__title {
    margin-bottom: 16rpx;
    font-size: 28rpx;
    font-weight: 600;
  }
  &__list {
    display: flex;
    flex-wrap: wrap;
    gap: 16rpx;
  }
  &__item {
    position: relative;
    width: 150rpx;
    height: 150rpx;
  }
  &__img {
    width: 100%;
    height: 100%;
    border-radius: 8rpx;
    background: $l-bg;
  }
  &__del {
    position: absolute;
    top: 0;
    right: 0;
    width: 44rpx;
    line-height: 44rpx;
    text-align: center;
    color: #fff;
    background: rgba(0, 0, 0, 0.5);
    border-radius: 0 8rpx 0 8rpx;
  }
  &__add {
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    box-sizing: border-box;
    border: 1rpx dashed #d9d9d9;
    border-radius: 8rpx;
    font-size: 24rpx;
    color: $l-text-3;
  }
  &__plus {
    font-size: 48rpx;
    line-height: 1.1;
  }
  &__file {
    margin-top: 16rpx;
    font-size: 26rpx;
    color: $l-primary;
  }
}
</style>
