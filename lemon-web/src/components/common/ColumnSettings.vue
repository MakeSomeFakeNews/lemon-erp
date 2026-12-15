<template>
  <a-popover trigger="click" placement="bottomRight">
    <template #title>
      <div class="column-title">
        <a-checkbox :checked="allChecked" :indeterminate="indeterminate" @change="toggleAll">{{ $t('components.toolbar.columns') }}</a-checkbox>
        <a @click="reset">{{ $t('components.toolbar.resetColumns') }}</a>
      </div>
    </template>
    <template #content>
      <div v-if="settings" class="column-tip">{{ $t('components.toolbar.columnsTip') }}</div>
      <div class="column-list">
        <div
          v-for="c in listed"
          :key="columnKey(c)"
          class="column-item"
          :class="{ dragging: dragKey === columnKey(c), 'drop-before': dropKey === columnKey(c) && dropAfter === false, 'drop-after': dropKey === columnKey(c) && dropAfter }"
          :draggable="canDrag(c)"
          @dragstart="onDragStart($event, c)"
          @dragover="onDragOver($event, c)"
          @dragleave="onDragLeave(c)"
          @drop="onDrop($event, c)"
          @dragend="onDragEnd"
        >
          <HolderOutlined v-if="canDrag(c)" class="drag-handle" />
          <a-tooltip v-else-if="settings" :title="$t('components.toolbar.fixedColumn')">
            <PushpinOutlined class="drag-handle fixed" />
          </a-tooltip>
          <a-checkbox :checked="checked?.includes(columnKey(c))" @change="(e) => toggle(columnKey(c), e.target.checked)">{{ c.title }}</a-checkbox>
        </div>
      </div>
    </template>
    <a-tooltip :title="$t('common.table.columns')">
      <a-button type="text">
        <template #icon><SettingOutlined /></template>
      </a-button>
    </a-tooltip>
  </a-popover>
</template>

<script setup>
import { computed, ref } from 'vue'
import { HolderOutlined, PushpinOutlined, SettingOutlined } from '@ant-design/icons-vue'
import { arrangeColumns, columnKey, isMovable } from '@/composables/useColumns'

/**
 * 列设置（TableToolbar 使用）：勾选显示的列；有 settings（useColumns 返回，见 tableSettingsOf）时可拖动调整列顺序，
 * 固定列、操作列不能拖动，始终在原位置；「恢复默认」显示全部列并恢复默认的顺序和列宽
 */
const props = defineProps({
  columns: { type: Array, required: true },
  checked: Array,
  settings: Object
})
const emit = defineEmits(['update:checked'])

const allKeys = computed(() => props.columns.map(columnKey))
const allChecked = computed(() => allKeys.value.every((k) => props.checked?.includes(k)))
const indeterminate = computed(() => !allChecked.value && allKeys.value.some((k) => props.checked?.includes(k)))

/** 按当前顺序列出：固定列、操作列在原位置 */
const listed = computed(() => arrangeColumns(props.columns, props.settings?.order.value))

const toggleAll = (e) => emit('update:checked', e.target.checked ? allKeys.value : [])
/** 勾选后按列定义的顺序保存（显示顺序由列顺序决定） */
const toggle = (key, on) => {
  const set = new Set(props.checked || [])
  on ? set.add(key) : set.delete(key)
  emit('update:checked', allKeys.value.filter((k) => set.has(k)))
}
function reset() {
  if (props.settings) props.settings.resetLayout()
  else emit('update:checked', allKeys.value)
}

// ------------------------------------------------------------ 拖动调整顺序
const canDrag = (c) => !!props.settings && isMovable(c)
const dragKey = ref(null)
const dropKey = ref(null)
const dropAfter = ref(null)

function onDragStart(e, c) {
  dragKey.value = columnKey(c)
  e.dataTransfer.effectAllowed = 'move'
  // Firefox 需要设置数据才会开始拖动
  e.dataTransfer.setData('text/plain', dragKey.value)
}
function onDragOver(e, c) {
  if (!dragKey.value || !canDrag(c) || columnKey(c) === dragKey.value) return
  e.preventDefault()
  const rect = e.currentTarget.getBoundingClientRect()
  dropKey.value = columnKey(c)
  dropAfter.value = e.clientY > rect.top + rect.height / 2
}
function onDragLeave(c) {
  if (dropKey.value === columnKey(c)) dropKey.value = null
}
function onDrop(e, c) {
  e.preventDefault()
  const from = dragKey.value
  const to = columnKey(c)
  const after = dropAfter.value
  onDragEnd()
  if (!from || from === to || !canDrag(c)) return
  const order = props.settings.order.value.filter((k) => k !== from)
  const index = order.indexOf(to)
  order.splice(after ? index + 1 : index, 0, from)
  props.settings.order.value = order
}
function onDragEnd() {
  dragKey.value = null
  dropKey.value = null
  dropAfter.value = null
}
</script>

<style scoped>
.column-title {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 16px;
  min-width: 180px;
}
.column-tip {
  max-width: 220px;
  margin-bottom: 6px;
  color: var(--app-text-3);
  font-size: 12px;
}
.column-list {
  display: flex;
  flex-direction: column;
  max-height: 60vh;
  overflow-y: auto;
}
.column-item {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 3px 4px;
  border-radius: 4px;
  border-top: 2px solid transparent;
  border-bottom: 2px solid transparent;
}
.column-item[draggable='true'] {
  cursor: move;
}
.column-item[draggable='true']:hover {
  background: var(--app-hover);
}
.column-item.dragging {
  opacity: 0.4;
}
.column-item.drop-before {
  border-top-color: var(--app-primary);
}
.column-item.drop-after {
  border-bottom-color: var(--app-primary);
}
.drag-handle {
  width: 14px;
  color: var(--app-text-3);
}
.drag-handle.fixed {
  cursor: default;
  font-size: 12px;
}
</style>
