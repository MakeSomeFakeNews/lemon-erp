import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { Modal, message } from 'ant-design-vue'
import { t } from '@/locales'

/** 提交时默认去掉的只读字段 */
const READONLY_FIELDS = ['createTime', 'updateTime', 'children']

const omit = (obj, keys) => Object.fromEntries(Object.entries(obj).filter(([k]) => !keys.includes(k)))

let prefilling = false
/**
 * 在 fn 中（同步部分）打开的表单视为已修改：数据不是用户在表单里录入的，而是预先填入的（如智能录入的识别结果），
 * 直接关闭也要二次确认，避免丢失。fn 必须同步调用 openCreate（之前不能有 await）
 */
export function asPrefilled(fn) {
  prefilling = true
  try {
    return fn()
  } finally {
    prefilling = false
  }
}

/**
 * 新增 / 编辑抽屉表单的通用逻辑，配合 FormDrawer 组件使用：
 * - openCreate / openEdit 打开表单，编辑时可通过 fetch 加载详情
 * - submit 校验并保存，根据是否有 id 调用 create / update
 * - 有未保存的修改时关闭会二次确认（asPrefilled 中打开的表单始终视为已修改）；Ctrl / ⌘ + Enter 快捷保存
 *
 * @param {object}   options
 * @param {Function} options.emptyForm  返回空表单
 * @param {Function} [options.beforeSubmit] 校验通过后、组装数据前执行，返回 false 中止保存（含键盘快捷键）
 * @param {Function} [options.beforeOpen] (record | null) => Promise，打开前加载下拉选项等依赖数据
 * @param {Function} [options.fetch]    (record) => Promise<详情>，不传则直接使用表格行数据
 * @param {Function} options.create     (payload) => Promise
 * @param {Function} options.update     (id, payload) => Promise
 * @param {Function} [options.toPayload] (form) => 提交数据，默认去掉 id 和只读字段
 * @param {Function} [options.afterSave] (id) => Promise，保存成功后、关闭前执行（如上传新建时暂存的附件），id 为单据 ID（新增时取 create 的返回值）
 * @param {Function} [options.onSuccess] 保存成功后回调，一般用于刷新列表
 * @param {string|Function} [options.successMessage] 保存成功的提示，函数在保存成功后取值（同一表单有多种保存方式时用）
 */
export function useFormDrawer(options) {
  const { emptyForm, beforeOpen, fetch, create, update, toPayload, afterSave, onSuccess, successMessage = t('common.msg.saveSuccess') } = options

  const open = ref(false)
  const loading = ref(false)
  const saving = ref(false)
  const formRef = ref()
  const form = ref(emptyForm())
  const snapshot = ref('')

  const isEdit = computed(() => form.value.id != null)
  const dirty = computed(() => open.value && !loading.value && JSON.stringify(form.value) !== snapshot.value)

  const markClean = () => (snapshot.value = JSON.stringify(form.value))
  // 快照置空：表单内容总与之不同，打开期间始终为已修改
  const markPrefilled = () => (snapshot.value = '')

  /** 打开抽屉并在 loading 状态下准备表单数据；失败时关闭抽屉（错误提示由请求拦截器统一处理） */
  async function show(initial, prepare) {
    const prefilled = prefilling
    form.value = initial
    open.value = true
    loading.value = true
    try {
      await prepare()
    } catch (e) {
      open.value = false
      throw e
    } finally {
      loading.value = false
    }
    prefilled ? markPrefilled() : markClean()
  }

  function openCreate(defaults = {}) {
    return show({ ...emptyForm(), ...defaults }, async () => {
      await beforeOpen?.(null)
    })
  }

  function openEdit(record) {
    return show({ ...emptyForm(), id: record.id }, async () => {
      const [detail] = await Promise.all([fetch ? fetch(record) : record, beforeOpen?.(record)])
      form.value = { ...emptyForm(), ...omit(detail, READONLY_FIELDS) }
    })
  }

  async function submit() {
    if (saving.value || loading.value) return
    try {
      await formRef.value?.validate()
    } catch {
      return // 校验失败，表单项会显示错误信息
    }
    saving.value = true
    try {
      if (options.beforeSubmit && !(await options.beforeSubmit())) return
      const { id, ...rest } = form.value
      const payload = toPayload ? toPayload(form.value) : omit(rest, READONLY_FIELDS)
      const created = id != null ? await update(id, payload) : await create(payload)
      await afterSave?.(id ?? created)
      message.success(typeof successMessage === 'function' ? successMessage() : successMessage)
      open.value = false
      onSuccess?.()
    } finally {
      saving.value = false
    }
  }

  function close() {
    if (!dirty.value) {
      open.value = false
      return
    }
    Modal.confirm({
      title: t('system.role.discardTitle'),
      content: t('components.formDrawer.discardContent'),
      okText: t('common.action.discard'),
      okType: 'danger',
      cancelText: t('system.role.keepEditing'),
      onOk: () => (open.value = false)
    })
  }

  function onKeydown(e) {
    if (open.value && e.key === 'Enter' && (e.ctrlKey || e.metaKey)) {
      e.preventDefault()
      submit()
    }
  }
  onMounted(() => window.addEventListener('keydown', onKeydown))
  onBeforeUnmount(() => window.removeEventListener('keydown', onKeydown))

  return { open, loading, saving, formRef, form, isEdit, dirty, openCreate, openEdit, submit, close }
}
