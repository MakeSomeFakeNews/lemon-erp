import { reactive } from 'vue'

export let BASE_CURRENCY = 'CNY'
export const baseMoney = reactive({ code: BASE_CURRENCY, symbol: '¥' })

export function setBaseCurrency(currency) {
  const code = currency?.code || 'CNY'
  BASE_CURRENCY = code
  baseMoney.code = code
  const symbol = currency?.symbol?.trim()
  baseMoney.symbol = symbol && /^[A-Za-z.\p{Sc} ]{1,10}$/u.test(symbol) ? symbol : (code === 'CNY' ? '¥' : code + ' ')
}
