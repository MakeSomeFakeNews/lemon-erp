import { computed, getCurrentInstance, onBeforeMount, onBeforeUnmount, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import dayjs from 'dayjs'
import { load, remove } from '@/utils/storage'
import { getPageSetting, loadTableSettings, setPageSetting, tableSettingsLoaded } from '@/utils/tableSettings'
import { useDictStore } from '@/store/dict'
import { textWidth } from '@/components/common/tableActions'
import { tableOf } from '@/composables/useTable'

export const columnKey = (c) => c.key || c.dataIndex

/** 没有写宽度的列（自适应剩余宽度，如备注）按此最小宽度计入横向滚动宽度 */
const DEFAULT_WIDTH = 80

/** 列宽合计：表格的 scroll.x 用它，与列定义保持一致（勾选列另加 32） */
export const sumWidth = (columns) => columns.reduce((sum, c) => sum + (Number(c.width) || DEFAULT_WIDTH), 0)

/** 标签左右内边距与边框 16、标签右外边距 8、单元格左右内边距 16、余量 6 */
const TAG_PAD = 46
/** 标签文字超过此宽度时在单词之间换行，不再加宽列 */
const TAG_MAX = 120

/**
 * 字典标签列的宽度：按当前语言最长的标签加宽（英文标签较长），较长的标签只在单词之间换行，不在单词中间断开；
 * 不小于列定义的宽度
 */
export function dictColumnWidth(width, labels = []) {
  if (!labels.length) return width
  const full = Math.max(...labels.map((l) => textWidth(l, 12)))
  const word = Math.max(...labels.flatMap((l) => String(l).split(/\s+/)).map((w) => textWidth(w, 12)))
  return Math.max(Number(width) || 0, Math.ceil(Math.min(full, TAG_MAX) + TAG_PAD), Math.ceil(word + TAG_PAD))
}

/** 表头文字（加粗，按 1.08 倍估算）单行放得下的列宽：英文表头较长时加宽，不折成两行；表头不是文字时不处理 */
const titleWidth = (title) => (typeof title === 'string' && title ? Math.ceil(textWidth(title) * 1.08) + 20 : 0)

/**
 * 拖动调整列宽（issue #160）：列定义上的回调。main.js 给 a-table 的 resizeColumn 事件设置了默认处理，调用拖动的列上的这个回调，
 * 各页面不用自己监听事件
 */
export const RESIZE = Symbol('resize')
/** 拖动列宽的范围 */
const MIN_WIDTH = 50
const MAX_WIDTH = 800
/** 每个列表最多保存的视图数、视图名称的最大长度 */
export const MAX_VIEWS = 20
export const VIEW_NAME_MAX = 30

/** 不能拖动调整顺序的列：固定在左 / 右侧的列、操作列，始终在原位置 */
export const isMovable = (c) => !c.fixed && columnKey(c) !== 'action'

/** 可拖动调整宽度的列：写了数字宽度的列（没写宽度的列自适应剩余宽度），操作列除外；列定义可写 resizable: false */
const isResizable = (c) => Number(c.width) > 0 && columnKey(c) !== 'action' && c.resizable !== false

/** 按列顺序（可移动列的 key）排列：固定列、操作列保持在原位置，其余位置依次放可移动的列；order 为空时不变 */
export function arrangeColumns(columns, order) {
  if (!order) return columns
  const byKey = new Map(columns.map((c) => [columnKey(c), c]))
  const movable = order.map((k) => byKey.get(k)).filter(Boolean)
  let i = 0
  return columns.map((c) => (isMovable(c) ? movable[i++] || c : c))
}

/** 按保存的顺序排列可移动的列：保存后新增的列按默认顺序插在它前面的列之后，已删除的列忽略 */
function mergeOrder(saved, defaults) {
  if (!Array.isArray(saved) || !saved.length) return [...defaults]
  const result = saved.filter((k, i) => defaults.includes(k) && saved.indexOf(k) === i)
  defaults.forEach((k, i) => {
    if (result.includes(k)) return
    const prev = defaults
      .slice(0, i)
      .reverse()
      .find((p) => result.includes(p))
    result.splice(prev ? result.indexOf(prev) + 1 : 0, 0, k)
  })
  return result
}

const sameList = (a, b) => a.length === b.length && a.every((v, i) => v === b[i])

/** 查询条件的快照：日期（dayjs）转为文本，空值存为 null（恢复时清空该条件），函数等不能保存的值忽略 */
function snapshotValue(v) {
  if (v === undefined || v === null || v === '') return null
  if (typeof v === 'function') return undefined
  if (dayjs.isDayjs(v)) return { $date: v.format('YYYY-MM-DD HH:mm:ss') }
  if (Array.isArray(v)) return v.map((x) => snapshotValue(x) ?? null)
  if (typeof v === 'object') {
    try {
      return JSON.parse(JSON.stringify(v))
    } catch {
      return undefined
    }
  }
  return v
}

function restoreValue(v) {
  if (v === null || v === undefined) return undefined
  if (Array.isArray(v)) return v.map(restoreValue)
  if (typeof v === 'object' && typeof v.$date === 'string' && Object.keys(v).length === 1) return dayjs(v.$date)
  return v
}

const newId = () => Date.now().toString(36) + Math.random().toString(36).slice(2, 6)

/**
 * 列设置：checked 为显示中的列 key，配合 TableToolbar 使用。所有列默认显示，不靠默认隐藏 / 合并字段解决宽度问题
 * （操作列用 components/common/TableActions 的图标按钮，宽度见 actionColumn）。
 * scrollX 为显示中的列宽合计，用作表格的 scroll.x（有勾选列时 + 32）：
 * 不要写死数字：写死的值比列宽合计大时各列被拉宽，用户隐藏列后表格仍然横向滚动
 * 列定义带 dict（字典标签列，也用于导出）且不是省略列时，宽度按字典标签自动加宽（dictColumnWidth）
 * options.sorter 为 useTable 返回的 sorter（或 useTableSort()）时，sortable: true 的列可点击列头排序（issue #122）
 *
 * 列表自定义（issue #160）：
 * - 写了数字宽度的列可拖动表头右边缘调整宽度；列设置中可拖动调整顺序（固定列、操作列不动），可「恢复默认」
 * - 传入 storageKey 时，隐藏列、列宽、顺序随用户保存到服务端（utils/tableSettings，登录后读取一次），换浏览器 / 电脑仍生效；
 *   以后新增的列默认显示。旧版本保存在本浏览器的隐藏列（table-hidden-columns:页面）第一次加载时迁移到服务端
 * - 自定义视图（需要 storageKey）：每个列表可保存多套命名视图（列的显示、顺序、宽度，可选当前查询条件和列头排序），
 *   切换、设为默认、重命名、删除；使用视图时调整的列自动保存到该视图，不使用视图时保存到「默认列表」；
 *   设了默认视图时打开页面按默认视图显示（地址栏带查询参数打开时不恢复视图的查询条件）。
 *   查询条件和排序取组件中唯一的 useTable（有多个时用 options.table 指定），没有时视图只保存列；排序取 options.sorter
 * 返回的 settings 由 TableToolbar 按传入的 columns 数组找到（tableSettingsOf），页面不用另外传入；
 * 列随条件变化（options.adjust：(columns) => 实际显示的列，如只显示启用的价格列、改标题）时，
 * TableToolbar 传 adjust 后的列和 :settings="settings"
 */
export function useColumns(columns, storageKey, options = {}) {
  const allKeys = columns.map(columnKey)
  const defaultOrder = columns.filter(isMovable).map(columnKey)
  const checked = ref([...allKeys])
  const order = ref([...defaultOrder])
  /** 拖动调整过的列宽：列 key → 宽度 */
  const widths = ref({})
  /** 不使用视图时的列设置（「默认列表」） */
  const base = ref({})
  const views = ref([])
  const defaultView = ref(null)
  /** 当前应用的视图（不保存，打开页面时为默认视图）；为 null 时是「默认列表」 */
  const activeView = ref(null)

  const dictStore = useDictStore()
  const dictTypes = [...new Set(columns.filter((c) => c.dict && !c.ellipsis).map((c) => c.dict))]
  dictTypes.forEach((type) => dictStore.load(type).catch(() => {}))
  const sized = computed(() =>
    (options.adjust ? options.adjust(columns) : columns).map((c) => {
      if (!Number(c.width)) return c
      const list = c.dict && !c.ellipsis ? dictStore.cache[c.dict] : null
      const width = Math.max(titleWidth(c.title), list ? dictColumnWidth(c.width, list.map((d) => d.label)) : c.width)
      return width === c.width ? c : { ...c, width }
    })
  )
  const arranged = computed(() => arrangeColumns(sized.value, order.value))
  const setWidth = (key, w) => {
    widths.value = { ...widths.value, [key]: Math.round(w) }
  }
  const visibleColumns = computed(() => {
    let cols = arranged.value.filter((c) => checked.value.includes(columnKey(c)))
    if (options.sorter) cols = options.sorter.columns(cols)
    // 拖动的宽度在排序图标加宽之后覆盖：拖动时取的是表头的实际宽度
    return cols.map((c) => {
      if (!isResizable(c)) return c
      const key = columnKey(c)
      return {
        ...c,
        width: widths.value[key] || c.width,
        resizable: true,
        minWidth: MIN_WIDTH,
        maxWidth: MAX_WIDTH,
        [RESIZE]: (w) => setWidth(key, w)
      }
    })
  })
  const scrollX = computed(() => sumWidth(visibleColumns.value))

  // ------------------------------------------------------------ 保存与恢复
  const instance = getCurrentInstance()
  const route = instance ? useRoute() : null
  const table = () => options.table || tableOf(instance)
  const sorter = () => options.sorter || null

  /** 当前的列设置（与默认相同的部分不保存） */
  function layout() {
    const value = {}
    const hidden = allKeys.filter((k) => !checked.value.includes(k))
    if (hidden.length) value.hidden = hidden
    if (!sameList(order.value, defaultOrder)) value.order = [...order.value]
    const w = Object.fromEntries(Object.entries(widths.value).filter(([k, v]) => allKeys.includes(k) && Number(v) > 0))
    if (Object.keys(w).length) value.widths = w
    return value
  }

  function applyLayout(l) {
    const hidden = new Set(Array.isArray(l?.hidden) ? l.hidden : [])
    checked.value = allKeys.filter((k) => !hidden.has(k))
    order.value = mergeOrder(l?.order, defaultOrder)
    widths.value = l?.widths && typeof l.widths === 'object' ? { ...l.widths } : {}
  }

  function pageValue() {
    const value = { ...base.value }
    if (views.value.length) value.views = views.value
    if (defaultView.value && views.value.some((v) => v.id === defaultView.value)) value.defaultView = defaultView.value
    return Object.keys(value).length ? value : null
  }

  /** 视图保存的查询条件和排序（没有时为空对象） */
  const querySort = (v) => (v.query ? { query: v.query, ...(v.sort ? { sort: v.sort } : {}) } : {})

  /**
   * 保存：调整的列（显示、顺序、宽度）记入当前视图，没有使用视图时记入「默认列表」；
   * 与缓存中的相同时不保存（恢复设置时触发的 watch 不会再保存一次）
   */
  function persist() {
    if (!storageKey) return
    const current = layout()
    if (activeView.value) {
      views.value = views.value.map((v) => (v.id === activeView.value ? { id: v.id, name: v.name, ...current, ...querySort(v) } : v))
    } else {
      base.value = current
    }
    const value = pageValue()
    if (JSON.stringify(value) === JSON.stringify(getPageSetting(storageKey))) return
    setPageSetting(storageKey, value).catch(() => {})
  }

  function restore(saved) {
    const layoutOnly = { ...saved }
    delete layoutOnly.views
    delete layoutOnly.defaultView
    base.value = layoutOnly
    applyLayout(saved)
    views.value = Array.isArray(saved?.views) ? saved.views : []
    defaultView.value = saved?.defaultView || null
  }

  /** 打开页面时应用默认视图；late：设置在页面首次查询之后才读取到，应用后重新查询 */
  function applyDefaultView(late) {
    const view = views.value.find((v) => v.id === defaultView.value)
    if (!view) return
    const withQuery = !route || !Object.keys(route.query || {}).length
    applyView(view.id, { withQuery, search: late })
  }

  if (storageKey) {
    const legacyKey = `table-hidden-columns:${storageKey}`
    const legacy = load(legacyKey, null)
    const legacyHidden = Array.isArray(legacy) ? legacy : legacy?.hidden
    const init = (late) => {
      const saved = getPageSetting(storageKey)
      if (saved) {
        restore(saved)
        if (late) applyDefaultView(true)
        else if (instance) onBeforeMount(() => applyDefaultView(false))
        if (legacy) remove(legacyKey)
      } else if (legacyHidden) {
        // 旧版本保存在本浏览器的隐藏列：迁移到服务端，保存成功后删除本地的
        applyLayout({ hidden: legacyHidden })
        base.value = layout()
        const value = pageValue()
        if (value) setPageSetting(storageKey, value, { immediate: true }).then(() => remove(legacyKey), () => {})
        else remove(legacyKey)
      }
    }
    if (tableSettingsLoaded()) {
      init(false)
    } else {
      // 设置还没读取完成（登录后打开的第一个页面）：先按本地的隐藏列显示，读取完成后应用
      if (legacyHidden) applyLayout({ hidden: legacyHidden })
      let alive = true
      if (instance) onBeforeUnmount(() => (alive = false))
      loadTableSettings().then(() => alive && init(true))
    }
    watch([checked, order, widths], persist, { deep: true })
  }

  // ------------------------------------------------------------ 视图
  /** 当前的查询条件快照（没有关联 useTable 时为 null） */
  function snapshotQuery() {
    const q = table()?.query
    if (!q) return null
    const result = {}
    Object.entries(q).forEach(([k, v]) => {
      const s = snapshotValue(v)
      if (s !== undefined) result[k] = s
    })
    return result
  }

  function snapshotSort() {
    const s = sorter()?.sort
    return s?.field && s.order ? { field: s.field, order: s.order } : null
  }

  /** 视图的内容：列设置，withQuery 时加上查询条件和排序 */
  function viewContent(withQuery) {
    const content = layout()
    if (withQuery) {
      content.query = snapshotQuery() || {}
      const s = snapshotSort()
      if (s) content.sort = s
    }
    return content
  }

  function saveViews(list) {
    views.value = list
    persist()
  }

  /** 把当前的列设置（和查询条件、排序）保存为新视图，并设为当前视图 */
  function saveView(name, { withQuery = false, asDefault = false } = {}) {
    const view = { id: newId(), name: name.trim().slice(0, VIEW_NAME_MAX), ...viewContent(withQuery) }
    if (asDefault) defaultView.value = view.id
    activeView.value = view.id
    saveViews([...views.value, view])
    return view
  }

  /** 用当前的查询条件和排序更新视图（列的调整随时自动保存到当前视图） */
  function updateView(id) {
    saveViews(views.value.map((v) => (v.id === id ? { id: v.id, name: v.name, ...viewContent(true) } : v)))
    activeView.value = id
  }

  /**
   * 切换到视图：应用列设置；视图保存了查询条件和排序时（withQuery 为 false 时不应用）恢复并重新查询。
   * id 为 null 时回到「默认列表」（不使用视图时的列设置，查询条件不变）
   *
   * @param search 恢复查询条件后是否重新查询（打开页面时在首次查询之前应用，不需要）
   */
  function applyView(id, { withQuery = true, search = true } = {}) {
    if (!id) {
      activeView.value = null
      applyLayout(base.value)
      return
    }
    const view = views.value.find((v) => v.id === id)
    if (!view) return
    applyLayout(view)
    activeView.value = id
    const tbl = table()
    if (!withQuery || !view.query || !tbl) return
    Object.entries(view.query).forEach(([k, v]) => {
      if (k in tbl.query) tbl.query[k] = restoreValue(v)
    })
    const s = sorter()
    if (s) {
      s.sort.field = view.sort?.field || null
      s.sort.order = view.sort?.order || null
    }
    if (search) tbl.search()
  }

  function setDefaultView(id) {
    defaultView.value = id
    persist()
  }

  function renameView(id, name) {
    saveViews(views.value.map((v) => (v.id === id ? { ...v, name: name.trim().slice(0, VIEW_NAME_MAX) } : v)))
  }

  /** 删除视图：删除的是当前视图时回到「默认列表」 */
  function deleteView(id) {
    if (defaultView.value === id) defaultView.value = null
    saveViews(views.value.filter((v) => v.id !== id))
    if (activeView.value === id) applyView(null)
  }

  /** 恢复默认：当前视图（或「默认列表」）的列恢复为全部显示、默认顺序和宽度 */
  function resetLayout() {
    applyLayout(null)
  }

  const settings = {
    storageKey,
    order,
    views,
    defaultView,
    activeView,
    canSaveQuery: () => !!table(),
    resetLayout,
    saveView,
    updateView,
    applyView,
    setDefaultView,
    renameView,
    deleteView
  }
  columnSettings.set(columns, settings)
  return { checked, visibleColumns, scrollX, settings }
}

/** 列定义数组 → useColumns 的设置（TableToolbar 按传入的 columns 找到对应的列顺序和视图） */
const columnSettings = new WeakMap()

export const tableSettingsOf = (columns) => (columns ? columnSettings.get(columns) || null : null)
