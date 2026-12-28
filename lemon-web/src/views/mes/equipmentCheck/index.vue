<template>
  <div class="table-page">
    <a-card :bordered="false" class="page-card table-card">
      <a-segmented v-model:value="tab" :options="tabs" class="tabs" />
      <CheckToday v-if="tab === 'today'" @open="(id) => detailRef.open(id)" />
      <CheckRecords v-else-if="tab === 'records'" @open="(id) => detailRef.open(id)" />
      <CheckMonth v-else />
    </a-card>
    <CheckDetail ref="detailRef" />
  </div>
</template>

<script setup>
import { ref } from 'vue'
import { useI18n } from 'vue-i18n'
import CheckDetail from './CheckDetail.vue'
import CheckMonth from './CheckMonth.vue'
import CheckRecords from './CheckRecords.vue'
import CheckToday from './CheckToday.vue'

/** 设备点检：今天的点检情况和录入、点检记录、月度点检表 */
const { t } = useI18n()
const tab = ref('today')
const tabs = ['today', 'records', 'month'].map((v) => ({ value: v, label: t(`mes.eqCheck.${v}`) }))
const detailRef = ref()
</script>

<style scoped>
.tabs {
  flex: none;
  align-self: flex-start;
  margin-bottom: 12px;
}
</style>
