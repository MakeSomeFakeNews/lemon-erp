import { reactive } from 'vue'
import { TABLE_SETTINGS_URL, deleteTableSetting, getTableSettings, saveTableSetting } from '@/api/profile'
import { useConfigStore } from '@/store/config'
import { getToken } from './auth'
import { load, remove, save } from './storage'

/**
 * 列表设置（issue #160）：每个列表页面（useColumns 的 storageKey）的隐藏列、列宽、列顺序和自定义视图，按用户保存在服务端。
 * 登录后读取一次全部页面的设置并缓存在内存中（不是每个表格一个请求），修改后按页面防抖保存；退出登录前、页面关闭时保存还没保存的修改。
 * 演示模式下所有人共用账号，只保存在本浏览器（localStorage）。
 *
 * 页面设置的结构：{ hidden: [列 key], order: [可移动列的 key], widths: { 列 key: 宽度 }, views: [视图], defaultView: 视图 id }，
 * 视图：{ id, name, hidden, order, widths, query?, sort? }（query / sort 为保存视图时可选的查询条件和列头排序）
 */

/** 修改后延迟保存，连续拖动列宽只保存一次 */
const SAVE_DELAY = 800
/** 演示模式的本地缓存前缀 */
const LOCAL_PREFIX = 'table-settings:'

const state = reactive({
  /** 已读取（读取失败时也为 true，按默认设置显示） */
  loaded: false,
  /** 读取失败：不保存，避免覆盖服务端已有的设置 */
  failed: false,
  pages: {}
})
let loading = null
/** 退出登录后加一：丢弃退出前发出的读取请求的结果 */
let generation = 0
/** 待保存的页面：页面标识 → 定时器 */
const timers = new Map()

const localOnly = () => useConfigStore().demoMode

/** 读取全部页面的设置（只请求一次，重复调用返回同一个 Promise）；登录后预先调用，页面打开时通常已读取完成 */
export function loadTableSettings() {
  if (state.loaded) return Promise.resolve()
  if (localOnly()) {
    state.loaded = true
    return Promise.resolve()
  }
  if (!loading) {
    const gen = generation
    loading = getTableSettings()
      .then((data) => {
        if (gen !== generation) return
        state.pages = data || {}
        state.failed = false
      })
      .catch(() => {
        if (gen === generation) state.failed = true
      })
      .finally(() => {
        if (gen !== generation) return
        state.loaded = true
        loading = null
      })
  }
  return loading
}

export const tableSettingsLoaded = () => state.loaded

/** 某个页面的设置，没有保存过时为 null */
export function getPageSetting(page) {
  if (!page) return null
  if (localOnly()) return load(LOCAL_PREFIX + page, null)
  return state.pages[page] || null
}

/**
 * 修改某个页面的设置（value 为 null 时删除，即恢复默认）：立即更新缓存，延迟保存到服务端
 *
 * @param immediate 立即保存，返回保存的 Promise（迁移本地设置时用，保存成功后再删除本地的旧设置）
 */
export function setPageSetting(page, value, { immediate = false } = {}) {
  if (!page) return Promise.resolve()
  if (localOnly()) {
    value ? save(LOCAL_PREFIX + page, value) : remove(LOCAL_PREFIX + page)
    return Promise.resolve()
  }
  if (value) state.pages[page] = value
  else delete state.pages[page]
  if (state.failed) return Promise.reject(new Error('table settings not loaded'))
  clearTimeout(timers.get(page))
  if (immediate) {
    timers.delete(page)
    return persist(page)
  }
  timers.set(
    page,
    setTimeout(() => {
      timers.delete(page)
      persist(page).catch(() => {})
    }, SAVE_DELAY)
  )
  return Promise.resolve()
}

function persist(page) {
  const value = state.pages[page]
  return value ? saveTableSetting(page, value) : deleteTableSetting(page)
}

/** 立即保存还没保存的修改（退出登录前） */
export async function flushTableSettings() {
  const pages = [...timers.keys()]
  pages.forEach((p) => clearTimeout(timers.get(p)))
  timers.clear()
  await Promise.all(pages.map((p) => persist(p).catch(() => {})))
}

/** 页面关闭、刷新时还没到保存时间的修改：用 keepalive 请求发出，页面卸载后浏览器继续发送 */
export function flushTableSettingsOnUnload() {
  if (!timers.size) return
  for (const [page, timer] of timers) {
    clearTimeout(timer)
    const value = state.pages[page]
    try {
      fetch(`/api${TABLE_SETTINGS_URL}/${page}`, {
        method: value ? 'PUT' : 'DELETE',
        keepalive: true,
        headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${getToken()}` },
        body: value ? JSON.stringify(value) : undefined
      })
    } catch {
      /* ignore */
    }
  }
  timers.clear()
}

/** 退出登录：清空缓存（另一个用户登录后重新读取） */
export function clearTableSettings() {
  timers.forEach((t) => clearTimeout(t))
  timers.clear()
  generation++
  state.loaded = false
  state.failed = false
  state.pages = {}
  loading = null
}
