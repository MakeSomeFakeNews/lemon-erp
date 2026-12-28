import { computed, onBeforeUnmount, ref } from 'vue'
import { tenantMigration } from '@/api/system/tenant'
import { TenantMigrationStatus } from '@/constants/enums'

const POLL_MS = 2000
const FINISHED = [TenantMigrationStatus.DONE, TenantMigrationStatus.FAILED]

/** 租户迁移 / 清理的进度：执行期间定时刷新，结束时调用 onFinish(state) */
export function useMigration(onFinish) {
  const info = ref({})
  const running = computed(() => !!info.value.state && !FINISHED.includes(info.value.state.status))
  let timer

  async function load(id) {
    stop()
    const wasRunning = running.value
    info.value = await tenantMigration(id)
    if (running.value) timer = setTimeout(() => load(id), POLL_MS)
    else if (wasRunning) onFinish?.(info.value.state)
  }
  function stop() {
    clearTimeout(timer)
  }
  function reset() {
    stop()
    info.value = {}
  }
  onBeforeUnmount(stop)
  return { info, running, load, reset }
}
