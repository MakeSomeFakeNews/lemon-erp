<template>
  <a-modal
    open
    :title="'图纸拆料 · ' + (state?.order.orderNo || '')"
    width="94vw"
    :style="{ top: '4vh' }"
    :footer="null"
    :mask-closable="false"
    @cancel="close"
  >
    <a-spin :spinning="busy">
      <div v-if="state" class="body">
        <div class="bar">
          <strong>销售明细</strong>
          <a-select style="min-width: 360px" :value="itemId" @change="changeItem">
            <a-select-option v-for="(i, n) in state.order.items" :key="i.id" :value="i.id">
              {{ n + 1 }} · {{ i.materialName }} {{ i.spec }} × {{ i.qty }} {{ i.unit }} · {{ status(i.id) }}
            </a-select-option>
          </a-select>
          <template v-if="editable">
            <a-button type="primary" @click="input.click()">上传 DWG</a-button>
            <input ref="input" hidden type="file" accept=".dwg" @change="upload" />
            <a-select
              v-if="state.tasks.length"
              placeholder="复用本单已有图纸"
              style="width: 235px"
              :value="undefined"
              @change="(id) => bind({ taskId: id })"
            >
              <a-select-option v-for="t in state.tasks" :key="t.id" :value="t.id"
                >#{{ t.id }} {{ t.file_name }}</a-select-option
              >
            </a-select>
            <a-popconfirm v-if="task" title="取消此行拆料并恢复普通用料？" @confirm="detach"
              ><a-button danger>取消拆料</a-button></a-popconfirm
            >
          </template>
          <a-button @click="historyOpen = true">操作记录</a-button>
        </div>
        <a-empty v-if="!task" description="本行沿用普通用料流程" />
        <div v-else class="bar">
          <a @click="download">#{{ task.id }} {{ task.file_name }} ↓</a>
          <span v-if="['RUNNING', 'QUEUED'].includes(task.status)">正在解析图纸…</span>
          <span v-if="task.error_message" class="warn">{{ task.error_message }}</span>
          <a-button v-if="layout && !('scene' in layout)" type="primary" @click="run(loadGeometry)"
            >加载高清图</a-button
          >
          <a-button v-if="editable" @click="bind({ taskId: task.id, retry: true })">重新解析</a-button>
          <a-select
            v-if="drawing"
            :disabled="!editable"
            :value="layoutName"
            style="width: 260px"
            @change="(v) => choose(v, null)"
          >
            <a-select-option v-for="l in drawing.layouts" :key="l.name" :value="l.name"
              >{{ l.name }} · {{ l.rows.length }} 条标注</a-select-option
            >
          </a-select>
          <span v-if="binding.snapshot_id">用料版本 #{{ binding.snapshot_id }}</span>
        </div>
        <template v-if="layout">
          <a-alert
            type="warning"
            show-icon
            :message="
              [
                layout.scene ? '请对照原图检查重复标注、甲供、漏项与单位。' : '当前仅有简图或标注，请对照原图核查。',
                ...drawing.warnings,
              ].join('　')
            "
          />
          <div class="insights">
            <b>图纸复核</b>
            <button @click="panel = 'notes'">
              图纸单位 <strong>{{ drawing.unit || '待核对' }}</strong>
            </button>
            <button @click="panel = 'blocks'">
              图块实例 <strong>{{ instances }}</strong>
            </button>
            <button @click="panel = 'groups'">
              重复标注 <strong>{{ repeated.length }} 组</strong>
            </button>
            <button @click="panel = 'links'">
              邻近关联 <strong>{{ links.length }}</strong>
            </button>
            <button @click="panel = 'frames'">
              嵌入对象 <strong>{{ frames.length }}</strong>
            </button>
            <small>图块按布局 · 重复与关联按选区 · 单位和嵌入对象按整图</small>
          </div>
          <a-drawer :open="!!panel" width="590" :title="titles[panel]" @close="panel = null">
            <template v-if="panel === 'notes'">
              <p>
                图纸声明单位　<b>{{ drawing.unit || '未确定' }}</b
                >　·　复核尺寸统一使用 mm
              </p>
              <pre v-for="note in drawing.notes" :key="note">{{ note }}</pre>
              <a-empty v-if="!drawing.notes?.length" description="未识别到单位声明" />
            </template>
            <template v-if="panel === 'blocks'">
              <p>统计当前布局所有可见插入实例，包括图框与嵌套块。实例数不直接计入用料。</p>
              <div class="entry" v-for="(n, key) in layout.blocks" :key="key">
                {{ key }} <b>{{ n }} 次</b>
              </div>
              <a-empty v-if="!instances" />
            </template>
            <template v-if="panel === 'groups'">
              <p>按选区内相同原文分组，可能包含不同视图。点击编号定位后逐项排除重复。</p>
              <div class="entry" v-for="g in repeated" :key="g[0].id">
                <div>
                  {{ g[0].raw }} <b>× {{ g.length }}</b>
                </div>
                <a-space wrap
                  ><a v-for="r in g" :key="r.id" @click="focusRow(r)">#{{ r.no }}</a></a-space
                >
              </div>
              <a-empty v-if="!repeated.length" />
            </template>
            <template v-if="panel === 'links'">
              <p>优先按图框归属，无图框时按同一块路径的锚点距离推荐，距离为布局坐标值。仅供定位，不自动合并用量。</p>
              <div class="entry" v-for="link in links" :key="link.source">
                <div>
                  <a @click="focusRow(byId.get(link.source))"
                    >#{{ byId.get(link.source).no }} {{ byId.get(link.source).raw }}</a
                  >
                  <div class="hint">
                    {{ link.basis }} · 建议关联 #{{ byId.get(link.target).no }} {{ byId.get(link.target).name }} · 相距
                    {{ link.distance }}
                  </div>
                </div>
                <a-button size="small" @click="editRow(byId.get(link.source))">核对与算量</a-button>
              </div>
              <a-empty v-if="!links.length" />
            </template>
            <template v-if="panel === 'frames'">
              <div v-for="f in frames" :key="f.layout + f.id" class="frame">
                <b>{{ f.type }} · {{ f.id }}</b
                >　{{ f.layout }}
                <p>{{ f.detail }}</p>
                <a-image v-if="f.preview" :src="'data:image/png;base64,' + f.preview" :alt="f.id" />
              </div>
              <a-empty v-if="!frames.length" />
            </template>
            <template v-if="panel === 'calc' && current">
              <div class="source">
                #{{ current.no || '手工' }}　{{ current.raw || current.name }}
                <div v-if="current.excluded">此行已排除，计算值仅供核对</div>
              </div>
              <a-form layout="vertical" :disabled="!editable">
                <a-form-item label="关联构件 · 仅记录归属，不合并数量">
                  <a-select
                    allow-clear
                    placeholder="选择选区内构件"
                    :value="current.linkedId"
                    :options="targets"
                    @change="
                      (v) => {
                        current.linkedId = v
                        touch()
                      }
                    "
                  />
                  <div v-if="suggestion" class="hint">
                    {{ links.find((l) => l.source === current.id)?.basis }}建议　#{{ suggestion.no }}
                    {{ suggestion.name }}
                    <a-button type="link" size="small" :disabled="!editable" @click="adopt">采用关联</a-button>
                  </div>
                </a-form-item>
                <a-form-item label="截面类型">
                  <a-radio-group v-model:value="current.measure.shape" button-style="solid" @change="recalc(current)">
                    <a-radio-button v-for="(label, key) in shapes" :key="key" :value="key">{{ label }}</a-radio-button>
                  </a-radio-group>
                </a-form-item>
                <div class="fields">
                  <a-form-item v-for="(label, key) in { count: '件数', length: '单长 mm' }" :key="key" :label="label">
                    <a-input-number
                      v-model:value="current[key]"
                      :precision="4"
                      :min="0"
                      style="width: 100%"
                      @change="recalc(current)"
                    />
                  </a-form-item>
                  <a-form-item v-for="(label, key) in fields" :key="key" :label="label">
                    <a-input-number
                      v-model:value="current.measure[key]"
                      :precision="4"
                      :min="0"
                      style="width: 100%"
                      @change="recalc(current)"
                    />
                  </a-form-item>
                </div>
              </a-form>
              <div class="results">
                <div v-for="(label, key) in { metres: '总长 m', area: '板面 m²', kg: '理论重量 kg' }" :key="key">
                  {{ label }}<strong>{{ measure(current)[key] ?? '—' }}</strong>
                </div>
              </div>
              <p class="hint">
                按单套净尺寸计算。管壁须小于最小外尺寸的一半。缺少参数或截面不适用时显示 —。修改参数将按 ERP
                单位重新计算净用量。
              </p>
              <a-button type="primary" @click="panel = null">返回复核表</a-button>
            </template>
          </a-drawer>
          <Drawing
            ref="viewer"
            :layout="layout"
            :model="drawing.layouts.find((l) => l.name.toLowerCase() === '*model_space')"
            :readonly="!editable"
            :region="region"
            :highlight="hover"
            :linked="byId.get(hover)?.linkedId || linkMap.get(hover)"
            @region="(v) => choose(layoutName, v)"
          />
          <div class="bar">
            <strong>单套净用量</strong> · 选中 {{ included }} 项 × {{ item.qty }} {{ item.unit }}
            <span>确认后替代本行默认 BOM。长度以毫米录入，订单合计按基本单位计算。</span>
            <a-button v-if="editable" size="small" @click="add">补录物料</a-button>
          </div>
          <div class="grid" @input="touch">
            <table>
              <thead>
                <tr>
                  <th>排除</th>
                  <th>原图标注</th>
                  <th>名称 / 规格</th>
                  <th>件数 / 单长 mm</th>
                  <th>关联与算量</th>
                  <th>ERP 物料</th>
                  <th>单套用量</th>
                  <th>订单合计</th>
                  <th>说明</th>
                </tr>
              </thead>
              <tbody>
                <tr
                  v-for="r in rows"
                  :key="r.id"
                  :id="'cad-row-' + r.id"
                  :class="{ off: r.excluded }"
                  @mouseenter="hover = r.id"
                  @mouseleave="hover = null"
                >
                  <td><a-checkbox :disabled="!editable" v-model:checked="r.excluded" @change="touch" /></td>
                  <td :title="r.id">
                    <a v-if="r.no" title="定位到图纸" @click="viewer.locate(r)">#{{ r.no }}</a>
                    {{ r.raw || '人工补录' }}
                    <div v-if="duplicates.has(r.id)" class="warn">重复标注，请核对</div>
                  </td>
                  <td>
                    <a-input :disabled="!editable" v-model:value="r.name" placeholder="名称" /><a-input
                      :disabled="!editable"
                      v-model:value="r.spec"
                      placeholder="规格"
                    />
                  </td>
                  <td>
                    <a-input-number
                      :disabled="!editable"
                      v-model:value="r.count"
                      :precision="4"
                      :min="0"
                      placeholder="件数"
                      @change="() => recalc(r)"
                    />
                    <a-input-number
                      :disabled="!editable"
                      v-model:value="r.length"
                      :precision="4"
                      :min="0"
                      placeholder="毫米"
                      @change="() => recalc(r)"
                    />
                  </td>
                  <td>
                    <a @click="editRow(r)"
                      >{{
                        r.linkedId
                          ? '已关联 #' + (byId.get(r.linkedId)?.no || '手工')
                          : linkMap.has(r.id)
                            ? '建议 #' + byId.get(linkMap.get(r.id)).no
                            : '核算'
                      }}
                      ›</a
                    >
                    <div v-if="measure(r).metres">{{ measure(r).metres }} m</div>
                    <div v-if="measure(r).area">{{ measure(r).area }} m²</div>
                    <div v-if="measure(r).kg">{{ measure(r).kg }} kg</div>
                  </td>
                  <td>
                    <MaterialSelect
                      :disabled="!editable"
                      v-model:value="r.materialId"
                      style="width: 205px"
                      @select="(m) => assign(r, m)"
                      @update:value="touch"
                    />
                  </td>
                  <td>
                    <a-input-number
                      :disabled="!editable"
                      :min="0"
                      :precision="4"
                      v-model:value="r.qty"
                      @change="touch"
                    />
                    {{ r.unit }}
                    <small v-if="r.qty === 0 && !r.excluded">用量不足或为零，请检查单位（最多四位小数）</small>
                  </td>
                  <td>{{ r.excluded || !r.qty ? '—' : roundQty(r.qty * item.qty) + ' ' + (r.unit || '') }}</td>
                  <td><a-input :disabled="!editable" v-model:value="r.note" placeholder="调整计算值请填原因" /></td>
                </tr>
              </tbody>
            </table>
          </div>
          <div v-if="editable" class="bar review-actions">
            <a-checkbox v-model:checked="checked">已对照原图核对范围、重复项、缺失项和净用量</a-checkbox>
            <a-button @click="save(false)">暂存并待复核</a-button>
            <a-button type="primary" :disabled="!checked || !included" @click="save(true)">确认本行用料</a-button>
          </div>
        </template>
      </div>
    </a-spin>
    <a-drawer v-model:open="historyOpen" title="最近 100 次操作" width="550">
      <div v-for="h in state?.history" :key="h.id">
        <a @click="showHistory(h)"
          >{{ h.create_time }} · {{ actionNames[h.action] || h.action }} · 行 {{ h.item_id || '全部' }} · 操作人
          {{ h.create_by }}</a
        >
        <pre v-if="historyId === h.id">{{ detail }}</pre>
      </div>
    </a-drawer>
  </a-modal>
</template>
<script setup>
import { computed, ref, shallowRef, onMounted, onUnmounted } from 'vue'
import { message } from 'ant-design-vue'
import { OrderStatus } from '@/constants/enums'
import request from '@/utils/request'
import MaterialSelect from '@/components/wms/MaterialSelect.vue'
import { infer, measure, usage, groups, roundQty } from './measure'
import Drawing from './Drawing.vue'

const props = defineProps({ orderId: [Number, String] })
const emit = defineEmits(['close'])
const api = '/cad/orders/' + props.orderId
const input = ref(),
  state = ref(),
  busy = ref(false),
  dirty = ref(false),
  itemId = ref(),
  checked = ref(false)
const historyOpen = ref(false),
  historyId = ref(),
  detail = ref(),
  hover = ref()
const viewer = ref()
const drawing = shallowRef(),
  layoutName = ref(),
  region = ref(),
  rows = ref([])
const item = computed(() => state.value?.order.items.find((i) => i.id === itemId.value))
const editable = computed(() => state.value?.order.status === OrderStatus.DRAFT)
const find = (id) => state.value.bindings.find((b) => b.item_id === id)
const binding = computed(() => find(itemId.value) || { revision: 0 })
const task = computed(
  () => binding.value.status !== 'DETACHED' && state.value.tasks.find((t) => t.id === binding.value.task_id),
)
const layout = computed(() => drawing.value?.layouts.find((l) => l.name === layoutName.value))
const included = computed(() => rows.value.filter((r) => !r.excluded).length)
const panel = ref(null),
  current = ref()
const titles = {
  notes: '单位与原图备注',
  blocks: '图块实例统计',
  frames: '嵌入对象 · 点击图片放大',
  links: '邻近标注与构件',
  groups: '重复标注',
  calc: '关联与算量',
}
const shapes = { plate: '板材', tube: '矩形管', round: '圆管', bar: '圆棒' }
const fields = computed(() => {
  const shape = current.value?.measure?.shape
  return {
    width: ['round', 'bar'].includes(shape) ? '外径 mm' : '宽度 mm',
    ...(shape === 'tube' ? { height: '高度 mm' } : {}),
    ...(shape === 'bar' ? {} : { thickness: '厚度 mm' }),
    density: '密度 kg/m³',
  }
})
const byId = computed(() => new Map(rows.value.map((r) => [r.id, r])))
const links = computed(() =>
  (layout.value?.links || []).filter((l) => byId.value.has(l.source) && byId.value.has(l.target)),
)
const linkMap = computed(() => new Map(links.value.map((l) => [l.source, l.target])))
const suggestion = computed(() => byId.value.get(linkMap.value.get(current.value?.id)))
const targets = computed(() =>
  rows.value
    .filter((r) => r !== current.value && r.name)
    .map((r) => ({ label: '#' + (r.no || '手工') + ' ' + r.name + ' ' + (r.spec || ''), value: r.id })),
)
const frames = computed(
  () => drawing.value?.layouts.flatMap((l) => (l.frames || []).map((f) => ({ ...f, layout: l.name }))) || [],
)
const instances = computed(() => Object.values(layout.value?.blocks || {}).reduce((a, b) => a + b, 0))
const repeated = computed(() => groups(rows.value))
const duplicates = computed(() => new Set(repeated.value.flat().map((r) => r.id)))
function focusRow(r) {
  panel.value = null
  viewer.value.locate(r)
  hover.value = r.id
  document.getElementById('cad-row-' + r.id)?.scrollIntoView({ block: 'nearest' })
}
function adopt() {
  current.value.linkedId = suggestion.value.id
  touch()
}
function editRow(r) {
  r.measure ??= {}
  current.value = r
  panel.value = 'calc'
}
const actionNames = {
  UPLOAD: '上传',
  BIND: '复用',
  RETRY: '重试',
  DOWNLOAD: '下载',
  PARSE_READY: '解析完成',
  PARSE_FAILED: '解析失败',
  SAVE: '暂存',
  CONFIRM: '确认',
  DETACH: '取消拆料',
  LOCK: '锁定',
  EDIT: '编辑后重审',
  DISABLE: '关闭功能',
  REOPEN: '回到草稿',
}
const status = (id) => ({ PENDING: '待复核', CONFIRMED: '已确认', LOCKED: '已锁定' })[find(id)?.status] || '普通'
const touch = () => {
  dirty.value = true
  checked.value = false
}
const discard = () => !dirty.value || window.confirm('放弃本次未保存的复核修改？')
const close = () => {
  if (discard()) emit('close')
}
let timer,
  disposed = false
async function run(action) {
  if (busy.value) return
  busy.value = true
  try {
    await action()
  } finally {
    busy.value = false
  }
}
async function loadGeometry() {
  const original = drawing.value
  const data = await request.get(api + '/preview/' + task.value.id + '/geometry', { timeout: 120000 })
  if (disposed || original !== drawing.value) return
  // Preserve all historical candidate IDs, corrections, region and matching results.
  const layouts = original.layouts.map((l) => {
    const next = data.layouts.find((v) => v.name === l.name)
    return next?.scene ? { ...l, lines: next.lines, scene: next.scene, frames: next.frames } : l
  })
  const model = data.layouts.find((l) => l.name.toLowerCase() === '*model_space')
  if (model && !layouts.some((l) => l.name === model.name)) layouts.push({ ...model, rows: [], links: [] })
  drawing.value = { ...original, layouts, warnings: [...new Set([...original.warnings, ...data.warnings])] }
}
function poll(id, delay = 3000) {
  clearTimeout(timer)
  timer = setTimeout(async () => {
    if (disposed || task.value?.id !== id) return
    if (busy.value) return poll(id)
    try {
      const result = await request.get(api + '/progress/' + id)
      if (disposed || task.value?.id !== id) return
      if (['QUEUED', 'RUNNING'].includes(result.status) || busy.value) return poll(id)
      await run(load)
    } catch {
      if (!disposed && task.value?.id === id) poll(id, Math.min(delay * 2, 30000))
    }
  }, delay)
}
async function load() {
  clearTimeout(timer)
  drawing.value = null
  rows.value = []
  checked.value = false
  dirty.value = false
  state.value = await request.get(api)
  if (!item.value) itemId.value = state.value.order.items[0]?.id
  if (!task.value) return
  if (['RUNNING', 'QUEUED'].includes(task.value.status) && !disposed) poll(task.value.id)
  if (task.value.status !== 'READY') return
  drawing.value = await request.get(api + '/preview/' + task.value.id)
  if (binding.value.review) {
    const saved = JSON.parse(binding.value.review)
    layoutName.value = saved.layout
    region.value = saved.region
    rows.value = saved.rows
  } else {
    const best = drawing.value.layouts.reduce((a, b) => (a.rows.length >= b.rows.length ? a : b))
    await populate(best.name, null)
  }
}
function changeItem(id) {
  if (!busy.value && discard()) {
    itemId.value = id
    run(load)
  }
}
function choose(name, box) {
  if (discard())
    run(async () => {
      await populate(name, box)
      touch()
    })
}
async function populate(name, box) {
  hover.value = null
  layoutName.value = name
  region.value = box
  rows.value = layout.value.rows
    .map((r, i) => ({ ...r, no: i + 1 }))
    .filter(({ x, y }) => !box || (x >= box[0] && x <= box[2] && y >= box[1] && y <= box[3]))
    .map((r) => {
      r.measure = infer(r, drawing.value.unit)
      return r
    })
  if (rows.value.length > 500) {
    message.warning('标注超过 500 项，请框选更小范围')
    rows.value = []
    return
  }
  if (rows.value.length && editable.value) {
    const matches = await request.post(api + '/match', rows.value)
    for (const r of rows.value) if (matches[r.id]) assign(r, matches[r.id])
  }
  dirty.value = false
  checked.value = false
}
function assign(r, m) {
  r.materialId = m.id
  r.unit = m.unit
  recalc(r)
}
function recalc(r) {
  touch()
  r.qty = usage(r)
}
function add() {
  rows.value.unshift({ id: 'manual:' + Date.now(), excluded: false })
  touch()
}
function upload(e) {
  const file = e.target.files[0]
  e.target.value = ''
  if (!file) return
  if (!/\.dwg$/i.test(file.name) || file.size > 32 * 1024 * 1024) return message.error('仅支持 32 MB 以内 DWG')
  bind({ file })
}
function bind(data) {
  if (!discard() || (task.value && !window.confirm('替换当前图纸并重新复核？'))) return
  run(async () => {
    const form = new FormData()
    for (const [k, v] of Object.entries({ ...data, revision: binding.value.revision })) form.append(k, v)
    await request.post(api + '/' + itemId.value + '/bind', form, { timeout: 120000 })
    await load()
  })
}
function detach() {
  run(async () => {
    await request.post(api + '/' + itemId.value + '/detach', null, { params: { revision: binding.value.revision } })
    await load()
  })
}
function save(confirm) {
  run(async () => {
    await request.post(
      api + '/' + itemId.value + '/review',
      {
        revision: binding.value.revision,
        taskId: task.value.id,
        layout: layoutName.value,
        region: region.value,
        rows: rows.value,
        checked: checked.value,
      },
      { params: { confirm } },
    )
    message.success(confirm ? '已确认用料，请按原流程提交订单' : '已暂存')
    await load()
  })
}
async function download() {
  const blob = await request.get(api + '/file/' + task.value.id, { responseType: 'blob' })
  const link = document.createElement('a')
  link.href = URL.createObjectURL(blob)
  link.download = task.value.file_name
  link.click()
  setTimeout(() => URL.revokeObjectURL(link.href), 10000)
}
async function showHistory(h) {
  const data = await request.get(api + '/history/' + h.id)
  historyId.value = h.id
  detail.value = data.detail
  try {
    detail.value = JSON.stringify(JSON.parse(data.detail), null, 2)
  } catch {
    /* 非 JSON 摘要 */
  }
}
onMounted(() => run(load))
onUnmounted(() => {
  disposed = true
  clearTimeout(timer)
})
</script>
<style scoped>
.insights,
.entry,
.results {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
}
.insights {
  background: #edf5fb;
  padding: 9px 14px;
  border-radius: 7px;
  color: #153a5c;
}
.insights button {
  border: 0;
  border-left: 1px solid #cbddec;
  background: none;
  cursor: pointer;
  padding-left: 16px;
}
.insights button:hover {
  text-decoration: underline;
}
.insights strong {
  color: #0064bd;
  margin-left: 5px;
}
.insights small {
  margin-left: auto;
  color: #566f82;
}
.entry {
  justify-content: space-between;
  border-bottom: 1px solid #e4eaf0;
  padding: 12px 0;
}
.hint {
  color: #60758b;
  font-size: 13px;
  margin-top: 8px;
}
.source,
.results {
  background: #edf6ff;
  color: #144c83;
  padding: 16px;
  border-radius: 8px;
  margin-bottom: 18px;
  white-space: pre-wrap;
}
.fields {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 0 16px;
}
.results {
  justify-content: space-around;
}
.results strong {
  display: block;
  font-size: 22px;
  font-variant-numeric: tabular-nums;
}
.frame {
  margin-bottom: 24px;
  border-bottom: 1px solid #e4eaf0;
  padding-bottom: 16px;
}
.frame p {
  color: #617789;
  margin: 6px 0;
}

.body {
  display: grid;
  grid-auto-rows: max-content;
  gap: 10px;
  max-height: 80vh;
  overflow: auto;
  grid-template-columns: minmax(0, 1fr);
}
.bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
}
.review-actions {
  position: sticky;
  bottom: 0;
  z-index: 3;
  background: white;
  padding: 10px 0;
  border-top: 1px solid #dfe7ef;
  justify-content: flex-end;
}
.grid {
  overflow: auto;
  max-height: clamp(180px, 26vh, 350px);
  min-height: 100px;
}
table {
  width: 100%;
  min-width: 1120px;
}
td,
th {
  padding: 6px;
  text-align: left;
  border-bottom: 1px solid #e3e8ee;
}
th {
  position: sticky;
  top: 0;
  background: #f1f5f9;
  z-index: 1;
}
td:nth-child(2) {
  max-width: 205px;
  overflow-wrap: anywhere;
}
td:nth-child(3) {
  width: 155px;
}
td:nth-child(4) {
  width: 110px;
}
.off {
  opacity: 0.75;
}
.warn {
  color: #ac5600;
}
pre {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
</style>
