<template>
  <a-popover v-model:open="open" trigger="click" placement="bottomRight">
    <template #title>{{ $t('components.tableViews.title') }}</template>
    <template #content>
      <div class="view-panel">
        <div v-if="!views.length" class="view-empty">{{ $t('components.tableViews.empty') }}</div>
        <div v-else class="view-item" :class="{ active: !activeId }">
          <a class="view-name" @click="apply(null)">
            <CheckOutlined v-if="!activeId" class="view-check" />
            {{ $t('components.tableViews.defaultList') }}
          </a>
        </div>
        <div v-for="v in views" :key="v.id" class="view-item" :class="{ active: v.id === activeId }">
          <a class="view-name" :title="v.name" @click="apply(v)">
            <CheckOutlined v-if="v.id === activeId" class="view-check" />
            {{ v.name }}
            <FilterOutlined v-if="v.query" class="view-flag" :title="$t('components.tableViews.withQuery')" />
          </a>
          <span class="view-actions">
            <a-tooltip :title="v.id === defaultId ? $t('components.tableViews.cancelDefault') : $t('components.tableViews.setDefault')">
              <a class="star" :class="{ 'is-default': v.id === defaultId }" @click="settings.setDefaultView(v.id === defaultId ? null : v.id)">
                <StarFilled v-if="v.id === defaultId" />
                <StarOutlined v-else />
              </a>
            </a-tooltip>
            <a-tooltip :title="$t('components.tableViews.rename')">
              <a @click="openRename(v)"><EditOutlined /></a>
            </a-tooltip>
            <a-popconfirm :title="$t('components.tableViews.confirmDelete', { name: v.name })" @confirm="settings.deleteView(v.id)">
              <a class="danger"><DeleteOutlined /></a>
            </a-popconfirm>
          </span>
        </div>
        <div class="view-footer">
          <a-button size="small" type="primary" :disabled="views.length >= MAX_VIEWS" @click="openSave">
            <template #icon><PlusOutlined /></template>{{ $t('components.tableViews.saveAs') }}
          </a-button>
          <a-tooltip v-if="active && settings.canSaveQuery()" :title="$t('components.tableViews.updateTip')">
            <a-button size="small" @click="update">{{ $t('components.tableViews.update') }}</a-button>
          </a-tooltip>
        </div>
        <div v-if="views.length >= MAX_VIEWS" class="view-empty">{{ $t('components.tableViews.tooMany', { n: MAX_VIEWS }) }}</div>
      </div>
    </template>
    <a-tooltip :title="active ? $t('components.tableViews.current', { name: active.name }) : $t('components.tableViews.title')">
      <a-button type="text" class="view-button">
        <template #icon><AppstoreOutlined /></template>
        <span v-if="active" class="view-button-name">{{ active.name }}</span>
      </a-button>
    </a-tooltip>
  </a-popover>

  <a-modal
    v-model:open="formOpen"
    :title="form.id ? $t('components.tableViews.renameTitle') : $t('components.tableViews.saveTitle')"
    :width="420"
    destroy-on-close
    @ok="submit"
  >
    <a-form layout="vertical" @submit.prevent="submit">
      <a-form-item :label="$t('components.tableViews.name')" required>
        <a-input v-model:value="form.name" :maxlength="VIEW_NAME_MAX" :placeholder="$t('components.tableViews.namePlaceholder')" autofocus />
      </a-form-item>
      <template v-if="!form.id">
        <a-form-item v-if="settings.canSaveQuery()" :extra="$t('components.tableViews.withQueryTip')">
          <a-checkbox v-model:checked="form.withQuery">{{ $t('components.tableViews.withQuery') }}</a-checkbox>
        </a-form-item>
        <a-form-item>
          <a-checkbox v-model:checked="form.asDefault">{{ $t('components.tableViews.asDefault') }}</a-checkbox>
        </a-form-item>
      </template>
    </a-form>
  </a-modal>
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { message } from 'ant-design-vue'
import {
  AppstoreOutlined,
  CheckOutlined,
  DeleteOutlined,
  EditOutlined,
  FilterOutlined,
  PlusOutlined,
  StarFilled,
  StarOutlined
} from '@ant-design/icons-vue'
import { MAX_VIEWS, VIEW_NAME_MAX } from '@/composables/useColumns'

/**
 * 列表的自定义视图（TableToolbar 使用，issue #160）：每套视图保存列的显示、顺序、宽度，可选当前查询条件和列头排序；
 * 点击切换（「默认列表」为不使用视图），星标设为打开页面时的默认视图，可重命名、删除；使用视图时调整的列自动保存到该视图，
 * 「更新查询条件」用当前的查询条件和排序更新视图。只保存在当前用户自己的设置中
 */
const props = defineProps({
  /** useColumns 返回的 settings */
  settings: { type: Object, required: true }
})

const { t } = useI18n()
const open = ref(false)
const views = computed(() => props.settings.views.value)
const activeId = computed(() => props.settings.activeView.value)
const defaultId = computed(() => props.settings.defaultView.value)
const active = computed(() => views.value.find((v) => v.id === activeId.value) || null)

/** v 为 null 时回到「默认列表」 */
function apply(v) {
  props.settings.applyView(v?.id || null)
  open.value = false
}

function update() {
  props.settings.updateView(active.value.id)
  message.success(t('components.tableViews.updated', { name: active.value.name }))
}

const formOpen = ref(false)
const form = reactive({ id: null, name: '', withQuery: true, asDefault: false })

function openSave() {
  Object.assign(form, { id: null, name: '', withQuery: props.settings.canSaveQuery(), asDefault: false })
  open.value = false
  formOpen.value = true
}

function openRename(v) {
  Object.assign(form, { id: v.id, name: v.name })
  open.value = false
  formOpen.value = true
}

function submit() {
  const name = form.name.trim()
  if (!name) {
    message.warning(t('components.tableViews.nameRequired'))
    return
  }
  if (views.value.some((v) => v.name === name && v.id !== form.id)) {
    message.warning(t('components.tableViews.nameExists', { name }))
    return
  }
  if (form.id) {
    props.settings.renameView(form.id, name)
  } else {
    props.settings.saveView(name, { withQuery: form.withQuery && props.settings.canSaveQuery(), asDefault: form.asDefault })
    message.success(t('components.tableViews.saved', { name }))
  }
  formOpen.value = false
}
</script>

<style scoped>
.view-panel {
  width: 260px;
}
.view-empty {
  color: var(--app-text-3);
  font-size: 12px;
  padding: 4px 0 8px;
}
.view-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 4px 6px;
  border-radius: 4px;
}
.view-item:hover,
.view-item.active {
  background: var(--app-hover);
}
.view-name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--app-text);
}
.view-item.active .view-name {
  color: var(--app-primary);
}
.view-check {
  margin-right: 2px;
}
.view-flag {
  margin-left: 4px;
  font-size: 12px;
  color: var(--app-text-3);
}
.view-actions {
  display: flex;
  gap: 8px;
  color: var(--app-text-3);
}
.view-actions a {
  color: var(--app-text-3);
}
.view-actions a:hover {
  color: var(--app-primary);
}
.view-actions a.star:hover,
.view-actions a.is-default {
  color: #faad14;
}
.view-actions a.danger:hover {
  color: #ff4d4f;
}
.view-footer {
  display: flex;
  gap: 8px;
  margin-top: 8px;
  padding-top: 8px;
  border-top: 1px solid var(--app-border);
}
.view-button-name {
  max-width: 120px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  vertical-align: bottom;
}
</style>
