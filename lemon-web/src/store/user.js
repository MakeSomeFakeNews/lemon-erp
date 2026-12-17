import { defineStore } from 'pinia'
import * as authApi from '@/api/auth'
import { getToken, setToken, removeToken } from '@/utils/auth'
import { tt, setCurrencyLabels } from '@/locales'
import { setBaseCurrency, baseMoney } from '@/utils/baseCurrency'
import { clearCurrencies } from '@/components/fin/currency'
import { useAppStore } from './app'
import { useDictStore } from './dict'
import { clearBizRules } from '@/composables/useBizRules'
import { clearMaterialCategories } from '@/composables/useMaterialCategories'
import { clearTableSettings, flushTableSettings, loadTableSettings } from '@/utils/tableSettings'

const ALL_PERMISSION = '*:*:*'

export const useUserStore = defineStore('user', {
  state: () => ({
    token: getToken(),
    user: null,
    roles: [],
    perms: [],
    /** SaaS 模式下当前租户的名称 */
    tenantName: null,
    /** 企业信息（打印抬头、开票信息等）：{ name, taxNo, address, phone, bankName, bankAccount, taxpayerType, accountingStandard }，名称未填写时为租户名称 */
    company: null,
    menus: [],
    routesLoaded: false
  }),
  getters: {
    displayName: (state) => state.user?.nickname || state.user?.username || '',
    /** 当前用户是否为超级管理员（平台的 admin 角色；其他租户的 admin 是租户管理员，权限以套餐为限） */
    isAdmin: (state) => state.perms.includes(ALL_PERMISSION)
  },
  actions: {
    /** @returns {Promise<boolean>} 是否需要修改密码（初始密码、被重置或已过期） */
    async login(form) {
      const { token, passwordExpired } = await authApi.login(form)
      setToken(token)
      this.token = token
      return passwordExpired
    },
    async loadUser() {
      const [info, menus] = await Promise.all([authApi.getInfo(), authApi.getMenus()])
      clearCurrencies()
      setBaseCurrency(info.baseCurrency)
      setCurrencyLabels(baseMoney.code, baseMoney.symbol)
      this.user = info.user
      this.roles = info.roles
      this.perms = info.perms
      this.tenantName = info.tenantName
      this.company = info.company
      this.menus = translateMenus(menus)
      useAppStore().applyServerSettings(info.uiSettings)
      // 列表设置（列宽、列顺序、自定义视图）预先读取一次，打开列表页面时不再等待
      loadTableSettings()
    },
    async logout() {
      await Promise.all([useAppStore().flushSettings(), flushTableSettings()])
      try {
        await authApi.logout()
      } finally {
        this.reset()
        useAppStore().resetTabs()
      }
    },
    reset() {
      useAppStore().stopSync()
      removeToken()
      clearCurrencies()
      setBaseCurrency()
      setCurrencyLabels(baseMoney.code, baseMoney.symbol)
      useDictStore().clear()
      clearBizRules()
      clearMaterialCategories()
      clearTableSettings()
      this.$reset()
      this.token = null
    },
    hasPerm(perm) {
      if (!perm) return true
      const list = Array.isArray(perm) ? perm : [perm]
      return this.perms.includes(ALL_PERMISSION) || list.some((p) => this.perms.includes(p))
    }
  }
})

/** 菜单名称按界面语言翻译（locales/<语言>/menu.js 按菜单 ID，没有译文时用数据库中的名称） */
export function translateMenus(menus) {
  return (menus || []).map((m) => ({ ...m, name: tt(`menu.${m.id}`, m.name), children: m.children && translateMenus(m.children) }))
}
