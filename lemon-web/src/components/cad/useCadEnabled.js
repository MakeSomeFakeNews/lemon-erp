import { ref, onActivated, onMounted, onDeactivated, onUnmounted } from 'vue'
import { bizRuleValues } from '@/api/system/customField'

// 缓存页再次激活或从其他标签返回时，重新确认当前租户开关。
export function useCadEnabled(applicable = true) {
  const enabled = ref(false)
  let active = false
  let version = 0
  async function refresh() {
    const request = ++version
    try {
      const values = await bizRuleValues(['cad.enabled'])
      if (request === version) enabled.value = String(values?.['cad.enabled']) === 'true'
    } catch {
      if (request === version) enabled.value = false
    }
  }
  function start() {
    if (!applicable || active) return
    active = true
    window.addEventListener('focus', refresh)
    refresh()
  }
  function stop() {
    version++
    active = false
    window.removeEventListener('focus', refresh)
  }
  onMounted(start)
  onActivated(start)
  onDeactivated(stop)
  onUnmounted(stop)
  return enabled
}
