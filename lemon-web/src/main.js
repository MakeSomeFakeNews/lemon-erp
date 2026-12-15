import { createApp } from 'vue'
import { createPinia } from 'pinia'
import Antd, { Select, Table, TreeSelect } from 'ant-design-vue'
import 'ant-design-vue/dist/reset.css'
import App from './App.vue'
import { i18n } from './locales'
import router from './router'
import perm from './directives/perm'
import { isHandledError } from './utils/request'
import { installEllipsisTitle } from './utils/ellipsisTitle'
import { RESIZE } from './composables/useColumns'
import './style.css'

// 下拉框默认按内容宽度展开（不窄于输入框），避免放在表格窄列中时选项被省略；过长的选项在 style.css 中换行
for (const comp of [Select, TreeSelect]) {
  comp.props.dropdownMatchSelectWidth = { type: [Boolean, Number], default: false }
}
// 拖动调整列宽（issue #160）：表格没有监听 resizeColumn 时，交给拖动的列上的回调（useColumns 给可调整宽度的列加上），各页面不用逐个监听
Table.props.onResizeColumn = { type: Function, default: (width, column) => column?.[RESIZE]?.(width) }

const app = createApp(App)
app.use(i18n)
app.use(createPinia())
app.use(router)
app.use(Antd)
app.directive('perm', perm)

// 接口错误已由请求拦截器提示，这里只记录其他未预期的错误
app.config.errorHandler = (err, instance, info) => {
  if (!isHandledError(err)) console.error(err, info)
}
window.addEventListener('unhandledrejection', (e) => {
  if (isHandledError(e.reason)) e.preventDefault()
})
installEllipsisTitle()
app.mount('#app')
