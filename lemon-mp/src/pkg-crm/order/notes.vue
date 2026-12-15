<template>
  <view>
    <l-card :title="t('crm.note.title')">
      <template #extra>{{ t('crm.note.count', { n: notes.length }) }}</template>
      <view v-for="n in notes" :key="n.id" class="dn__item">
        <view class="dn__head">
          <l-tag v-if="n.issueType" :text="dictText(dict.scm_doc_issue_type, n.issueType)" :color="dictColor(dict.scm_doc_issue_type, n.issueType)" />
          <l-tag v-if="n.status" :text="dictText(dict.scm_doc_issue_status, n.status)" :color="dictColor(dict.scm_doc_issue_status, n.status)" />
          <text v-if="n.materialId" class="dn__material">{{ [n.materialCode, n.materialName].filter(Boolean).join(' ') }}</text>
        </view>
        <view class="dn__content">{{ n.content }}</view>
        <view class="l-muted dn__sub">{{ n.createByName || '-' }} · {{ n.createTime }}</view>
      </view>
      <l-empty v-if="loaded && !notes.length" :text="t('crm.note.empty')" />
    </l-card>

    <l-card v-if="canAdd" :title="t('crm.note.add')">
      <view class="l-muted dn__hint">{{ t('crm.note.hint') }}</view>
      <l-field v-if="lines.length" :label="t('crm.note.line')">
        <picker :range="lineOptions" range-key="label" @change="(e) => (form.lineId = lineOptions[e.detail.value].id)">
          <view class="l-input">{{ lineLabel }}</view>
        </picker>
      </l-field>
      <l-field :label="t('crm.note.content')" required>
        <textarea v-model="form.content" class="l-textarea" maxlength="1000" :placeholder="t('crm.note.contentPh')" placeholder-class="l-placeholder" />
      </l-field>
      <l-field :label="t('crm.note.asIssue')">
        <switch :checked="form.asIssue" color="#1677ff" style="transform: scale(0.8)" @change="(e) => (form.asIssue = e.detail.value)" />
      </l-field>
      <l-field v-if="form.asIssue" :label="t('crm.note.issueType')" required>
        <picker :range="dict.scm_doc_issue_type" range-key="label" @change="(e) => (form.issueType = dict.scm_doc_issue_type[e.detail.value].value)">
          <view class="l-input" :class="{ 'l-placeholder': !form.issueType }">
            {{ form.issueType ? dictText(dict.scm_doc_issue_type, form.issueType) : t('common.pleaseSelect') }}
          </view>
        </picker>
      </l-field>
    </l-card>
    <template v-if="canAdd">
      <view class="l-footer-space" />
      <view class="l-footer">
        <button class="l-btn" :loading="busy" :disabled="busy" @click="submit">{{ t('common.submit') }}</button>
      </view>
    </template>
  </view>
</template>

<script setup>
import { computed, ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import { useI18n } from '@/locales'
import { addDocNote, getSalesOrder, getSalesOut, listDocNotes } from '@/api/crm'
import { hasPerm } from '@/store/user'
import { dictColor, dictText, useDict } from '@/store/dict'

/**
 * 单据备注：查看和追加（销售订单 scm_sales、销售出库 scm_salesOut），可关联明细商品、登记为待处理事项；
 * 不改变单据本身。参数 bizType、bizId、doc（单据号，用于标题）
 */
const { t } = useI18n()
const dict = useDict('scm_doc_issue_type', 'scm_doc_issue_status')
const canAdd = computed(() => hasPerm('scm:docNote:add'))
const LOADERS = { scm_sales: getSalesOrder, scm_salesOut: getSalesOut }

const bizType = ref('')
const bizId = ref(null)
const notes = ref([])
const loaded = ref(false)
const lines = ref([])
const busy = ref(false)
const form = ref({ lineId: null, content: '', asIssue: false, issueType: null })

const lineOptions = computed(() => [
  { id: null, label: t('crm.note.wholeDoc') },
  ...lines.value.map((l) => ({ id: l.id, label: [l.materialCode, l.materialName, l.spec].filter(Boolean).join(' ') }))
])
const lineLabel = computed(() => lineOptions.value.find((o) => o.id === form.value.lineId)?.label || t('crm.note.wholeDoc'))

async function load() {
  try {
    notes.value = await listDocNotes(bizType.value, bizId.value)
  } catch {
    // 错误已提示
  } finally {
    loaded.value = true
  }
}

onLoad(async (q) => {
  bizType.value = q.bizType
  bizId.value = Number(q.bizId)
  if (q.doc) uni.setNavigationBarTitle({ title: t('crm.note.titleOf', { doc: decodeURIComponent(q.doc) }) })
  load()
  const loader = LOADERS[bizType.value]
  if (loader && canAdd.value) {
    const doc = await loader(bizId.value).catch(() => null)
    lines.value = doc?.items || []
  }
})

async function submit() {
  const content = form.value.content.trim()
  if (!content) return uni.showToast({ title: t('common.required', { name: t('crm.note.content') }), icon: 'none' })
  if (form.value.asIssue && !form.value.issueType) {
    return uni.showToast({ title: t('common.required', { name: t('crm.note.issueType') }), icon: 'none' })
  }
  busy.value = true
  try {
    await addDocNote(bizType.value, bizId.value, {
      lineId: form.value.lineId,
      content,
      issueType: form.value.asIssue ? form.value.issueType : null
    })
  } catch {
    return
  } finally {
    busy.value = false
  }
  uni.showToast({ title: t('common.success'), icon: 'success' })
  form.value = { lineId: null, content: '', asIssue: false, issueType: null }
  load()
}
</script>

<style lang="scss">
.dn {
  &__item {
    padding: 18rpx 0;
    border-bottom: 1rpx solid $l-border;
    &:last-child {
      border-bottom: none;
    }
  }
  &__head {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 12rpx;
  }
  &__material {
    font-size: 26rpx;
    font-weight: 600;
  }
  &__content {
    margin-top: 8rpx;
    font-size: 28rpx;
    white-space: pre-wrap;
    word-break: break-all;
  }
  &__sub {
    margin-top: 4rpx;
    font-size: 22rpx;
  }
  &__hint {
    font-size: 22rpx;
    margin-bottom: 8rpx;
  }
}
</style>
