<template>
  <div class="table-toolbar">
    <div class="toolbar-left">
      <slot />
    </div>
    <div class="toolbar-right">
      <slot name="extra" />
      <a-tooltip v-if="exporter" :title="$t('components.toolbar.export')">
        <a-button type="text" :loading="exporting" @click="doExport">
          <template #icon><DownloadOutlined /></template>
        </a-button>
      </a-tooltip>
      <a-tooltip v-if="showSearch !== undefined" :title="showSearch ? $t('common.table.hideSearch') : $t('common.table.showSearch')">
        <a-button type="text" @click="emit('update:showSearch', !showSearch)">
          <template #icon><SearchOutlined /></template>
        </a-button>
      </a-tooltip>
      <a-tooltip :title="$t('common.action.refresh')">
        <a-button type="text" @click="emit('refresh')">
          <template #icon><ReloadOutlined /></template>
        </a-button>
      </a-tooltip>
      <a-dropdown v-if="size" trigger="click">
        <a-tooltip :title="$t('common.table.density')">
          <a-button type="text">
            <template #icon><ColumnHeightOutlined /></template>
          </a-button>
        </a-tooltip>
        <template #overlay>
          <a-menu :selected-keys="[size]" @click="({ key }) => emit('update:size', key)">
            <a-menu-item key="large">{{ $t('components.toolbar.large') }}</a-menu-item>
            <a-menu-item key="middle">{{ $t('components.toolbar.middle') }}</a-menu-item>
            <a-menu-item key="small">{{ $t('components.toolbar.small') }}</a-menu-item>
          </a-menu>
        </template>
      </a-dropdown>
      <TableViews v-if="settings?.storageKey" :settings="settings" />
      <ColumnSettings v-if="columns" :columns="columns" :checked="checked" :settings="settings" @update:checked="(v) => emit('update:checked', v)" />
    </div>
  </div>
</template>

<script setup>
import { computed, ref } from 'vue'
import { ColumnHeightOutlined, DownloadOutlined, ReloadOutlined, SearchOutlined } from '@ant-design/icons-vue'
import ColumnSettings from '@/components/common/ColumnSettings.vue'
import TableViews from '@/components/common/TableViews.vue'
import { arrangeColumns, columnKey, tableSettingsOf } from '@/composables/useColumns'

/**
 * 表格工具栏：默认插槽放操作按钮；右侧为搜索显隐、刷新、密度、自定义视图、列设置。
 * 不传 size / columns / showSearch 时对应功能不显示；传 exporter（useTable 的 exportAll）时显示导出，
 * 导出当前显示的列（按调整后的列顺序）。
 * columns 为传给 useColumns 的同一个数组时，按它找到列顺序和视图（tableSettingsOf）：列设置可拖动调整顺序、「恢复默认」恢复顺序和列宽；
 * useColumns 传了 storageKey 时显示自定义视图（issue #160）
 */
const props = defineProps({
  size: String,
  columns: Array,
  checked: Array,
  showSearch: { type: Boolean, default: undefined },
  exporter: Function,
  /** useColumns 返回的 settings：columns 不是传给 useColumns 的数组时（如 options.adjust 调整后的列）传入 */
  settings: Object
})
const emit = defineEmits(['refresh', 'update:size', 'update:checked', 'update:showSearch'])

const settings = computed(() => props.settings || tableSettingsOf(props.columns))

const exporting = ref(false)
async function doExport() {
  exporting.value = true
  try {
    const cols = arrangeColumns(props.columns || [], settings.value?.order.value).filter((c) => !props.checked || props.checked.includes(columnKey(c)))
    await props.exporter(cols)
  } finally {
    exporting.value = false
  }
}
</script>

<style scoped>
.table-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 16px;
}
.toolbar-left {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.toolbar-right {
  display: flex;
  align-items: center;
  gap: 2px;
  margin-left: auto;
}
</style>
