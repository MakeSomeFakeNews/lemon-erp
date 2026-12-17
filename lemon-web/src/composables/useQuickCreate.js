import { onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useUserStore } from '@/store/user'

// 只在从工作台进入单据页面时消费一次，不在刷新、切换筛选或返回列表时重新打开。
export function useQuickCreate(perm, open) {
  const route = useRoute()
  const router = useRouter()
  const user = useUserStore()
  onMounted(() => {
    if (route.query.quickCreate !== '1' || route.query.id || route.query.create) return
    router.replace({ query: { ...route.query, quickCreate: undefined } })
    if (user.hasPerm(perm)) open()
  })
}
