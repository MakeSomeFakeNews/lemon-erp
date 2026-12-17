<template>
  <a-button v-if="available.length" type="primary" @click="show">
    <template #icon><PlusOutlined /></template>{{ t('dashboard.create') }}
  </a-button>
  <a-modal v-model:open="open" :title="t('dashboard.create')" :footer="null" width="min(640px, 95vw)">
    <a-input v-model:value="keyword" allow-clear :placeholder="t('dashboard.findDoc')" @press-enter="go(matches[0])">
      <template #prefix><SearchOutlined /></template>
    </a-input>
    <div v-if="matches.length" class="choices">
      <a-button v-for="item in matches" :key="item.path" @click="go(item)">
        <template #icon><MenuIcon :name="item.icon || 'FileTextOutlined'" /></template>
        {{ item.title }}
      </a-button>
    </div>
    <a-empty v-else :description="t('common.msg.noData')" />
  </a-modal>
</template>

<script setup>
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { PlusOutlined, SearchOutlined } from '@ant-design/icons-vue'
import MenuIcon from '@/components/MenuIcon.vue'
import { useUserStore } from '@/store/user'
import { t } from '@/locales'

const props = defineProps({ pages: { type: Array, required: true } })
const user = useUserStore()
const router = useRouter()
const open = ref(false)
const keyword = ref('')
const entries = [
  ['/scm/quotation', 'scm:quotation:add'],
  ['/scm/sales', 'scm:sales:add'],
  ['/scm/sales-out', 'scm:salesOut:add'],
  ['/scm/sales-return', 'scm:salesReturn:add'],
  ['/scm/requisition', 'scm:requisition:add'],
  ['/scm/purchase', 'scm:purchase:add'],
  ['/scm/purchase-in', 'scm:purchaseIn:add'],
  ['/scm/purchase-return', 'scm:purchaseReturn:add'],
  ['/wms/in', 'wms:in:add'],
  ['/wms/out', 'wms:out:add'],
  ['/wms/transfer', 'wms:transfer:add'],
  ['/mes/wo', 'mes:wo:add'],
  ['/fin/receipt', 'fin:receipt:add'],
  ['/fin/payment', 'fin:payment:add'],
  ['/fin/voucher', 'fin:voucher:add'],
  ['/fin/claim', 'fin:claim:add']
]
const available = computed(() => entries.filter(([, perm]) => user.hasPerm(perm))
  .map(([path]) => props.pages.find((page) => page.path === path)).filter(Boolean))
const matches = computed(() => available.value.filter((p) => p.title.toLowerCase().includes(keyword.value.trim().toLowerCase())))
function show() {
  keyword.value = ''
  open.value = true
}
function go(item) {
  if (!item) return
  open.value = false
  router.push({ path: item.path, query: { quickCreate: '1' } })
}
</script>

<style scoped>
.choices {
  margin-top: 16px;
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(156px, 1fr));
  gap: 10px;
}
.choices button {
  height: 42px;
  text-align: left;
  overflow: hidden;
  text-overflow: ellipsis;
}
</style>
