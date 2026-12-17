import { CashAccountType } from '@/constants/enums'

const methodByType = {
  [CashAccountType.BANK]: 'TRANSFER',
  [CashAccountType.CASH]: 'CASH',
  [CashAccountType.ALIPAY]: 'ONLINE',
  [CashAccountType.WECHAT]: 'ONLINE'
}

export function accountMethod(account, options) {
  const method = methodByType[account?.type]
  return options.some((o) => o.value === method) ? method : undefined
}
