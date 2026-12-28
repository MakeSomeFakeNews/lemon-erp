import request from '@/utils/request'

const ids = (v) => [].concat(v).join(',')

/** 会计科目 */
export const accountTree = (params) => request.get('/fin/account', { params })
/** 全部科目（含上级），账簿、预算选择 */
export const allAccounts = () => request.get('/fin/account/all')
/** 启用的末级科目 */
export const accountOptions = () => request.get('/fin/account/options')
/** 指定科目（科目范围用途：库存现金 CASH、银行存款 BANK、其他货币资金 OTHER_FUNDS）当前使用的科目编码：{ CASH: '1001', BANK: '1002', OTHER_FUNDS: '1012' } */
export const accountScopes = () => request.get('/fin/account/scopes')
/** 页面中写的预置科目编码（按企业会计准则）在当前会计制度下的编码：{ '6602': '5602' }（小企业会计准则） */
export const accountPresetCodes = (codes) => request.get('/fin/account/preset-codes', { params: { codes: codes.join(',') } })
export const addAccount = (data) => request.post('/fin/account', data)
export const updateAccount = (id, data) => request.put(`/fin/account/${id}`, data)
export const changeAccountStatus = (id, status) => request.put(`/fin/account/${id}/status`, { status })
export const deleteAccount = (id) => request.delete(`/fin/account/${ids(id)}`)

/** 凭证 */
export const pageVoucher = (params) => request.get('/fin/voucher', { params })
export const getVoucher = (id) => request.get(`/fin/voucher/${id}`)
export const addVoucher = (data) => request.post('/fin/voucher', data)
export const updateVoucher = (id, data) => request.put(`/fin/voucher/${id}`, data)
export const deleteVoucher = (id) => request.delete(`/fin/voucher/${ids(id)}`)
/** action：audit / unaudit / post（记账不可撤销，更正用红字冲销） */
export const voucherAction = (action, id) => request.post(`/fin/voucher/${action}/${ids(id)}`)

/** 会计期间 */
export const pagePeriod = (params) => request.get('/fin/period', { params })
export const closePeriod = (period) => request.post(`/fin/period/${period}/close`)
export const reopenPeriod = (period) => request.post(`/fin/period/${period}/reopen`)

/** 账簿与报表，期间格式 yyyyMM */
export const trialBalance = (params) => request.get('/fin/report/trial-balance', { params })
export const ledger = (params) => request.get('/fin/report/ledger', { params })
/** 辅助核算余额：{ dimension: project | customer | supplier, begin, end, accountId? } */
export const auxBalance = (params) => request.get('/fin/report/aux', { params })
export const balanceSheet = (period) => request.get('/fin/report/balance-sheet', { params: { period } })
export const incomeStatement = (period) => request.get('/fin/report/income', { params: { period } })
export const incomeTrend = (period) => request.get('/fin/report/income/trend', { params: { period } })

/** 应收 / 应付：kind = ar | ap */
export const pageBill = (kind, params) => request.get(`/fin/bill/${kind}`, { params })
export const shipmentReceivables = (shipmentId) => request.get('/fin/bill/ar/shipment/' + shipmentId)
export const unsettledBills = (kind, partnerId) => request.get(`/fin/bill/${kind}/unsettled`, { params: { partnerId } })
export const billAging = (kind, params) => request.get(`/fin/bill/${kind}/aging`, { params })
/** 往来汇总：一个往来单位一行（期初、单据余额、预收预付、坏账、收付款折让、净欠款），合计另取 */
export const billSummary = (kind, params) => request.get(`/fin/bill/${kind}/summary`, { params })
export const billSummaryTotal = (kind, params) => request.get(`/fin/bill/${kind}/summary/total`, { params })
export const addBill = (kind, data) => request.post(`/fin/bill/${kind}`, data)
export const deleteBill = (kind, id) => request.delete(`/fin/bill/${kind}/${ids(id)}`)
/** 返回生成的凭证数 */
export const previewBillVouchers = (kind, id) => request.get(`/fin/bill/${kind}/voucher/preview/${ids(id)}`)
export const billVoucher = (kind, id) => request.post(`/fin/bill/${kind}/voucher/${ids(id)}`)

/** 收款 / 付款：kind = receipt | payment */
export const posCheckout = (data) => request.post('/fin/pos', data)
export const posTicket = (id) => request.get('/fin/pos/' + id)
export const pageSettlement = (kind, params) => request.get(`/fin/settlement/${kind}`, { params })
export const getSettlement = (kind, id) => request.get(`/fin/settlement/${kind}/${id}`)
export const addSettlement = (kind, data) => request.post(`/fin/settlement/${kind}`, data)
/** 修改草稿或已拒绝的付款单；确认草稿（核销生效或提交付款审批） */
export const updateSettlement = (kind, id, data) => request.put(`/fin/settlement/${kind}/${id}`, data)
export const confirmSettlement = (kind, id) => request.post(`/fin/settlement/${kind}/${id}/confirm`)
/** 往来单位可以冲抵的预收 / 预付款 */
export const settlementAdvances = (kind, partnerId) => request.get(`/fin/settlement/${kind}/advances`, { params: { partnerId } })
export const deleteSettlement = (kind, id) => request.delete(`/fin/settlement/${kind}/${ids(id)}`)
export const settlementVoucher = (kind, id) => request.post(`/fin/settlement/${kind}/voucher/${ids(id)}`)
/** 折让记录：已生效收付款中有折让的核销明细 */
export const pageSettlementDiscounts = (kind, params) => request.get(`/fin/settlement/${kind}/discounts`, { params })

/** 固定资产 */
export const pageAsset = (params) => request.get('/fin/asset', { params })
export const getAsset = (id) => request.get(`/fin/asset/${id}`)
export const addAsset = (data) => request.post('/fin/asset', data)
export const updateAsset = (id, data) => request.put(`/fin/asset/${id}`, data)
export const deleteAsset = (id) => request.delete(`/fin/asset/${ids(id)}`)
/** 返回处置凭证 ID */
/** data：{ date, income, expense, settleAccountId, remark } */
export const disposeAsset = (id, data) => request.post(`/fin/asset/${id}/dispose`, data)
export const pageDepreciation = (params) => request.get('/fin/asset/depreciation', { params })
export const depreciate = (period) => request.post(`/fin/asset/depreciation/${period}`)
export const undoDepreciation = (period) => request.delete(`/fin/asset/depreciation/${period}`)
/** data：{ moveType: ASSIGN | RETURN | TRANSFER, moveDate, deptId, userId, location, remark } */
export const moveAsset = (id, data) => request.post(`/fin/asset/${id}/move`, data)
export const assetMoves = (id) => request.get(`/fin/asset/${id}/moves`)

/** 资产盘点 */
export const pageAssetCheck = (params) => request.get('/fin/asset-check', { params })
export const getAssetCheck = (id) => request.get(`/fin/asset-check/${id}`)
/** data：{ checkDate, deptId, location, remark }，返回盘点单 ID */
export const addAssetCheck = (data) => request.post('/fin/asset-check', data)
/** data：{ result, actualDeptId, actualUserId, actualLocation, remark } */
export const recordAssetCheck = (id, itemId, data) => request.put(`/fin/asset-check/${id}/items/${itemId}`, data)
export const addAssetGain = (id, data) => request.post(`/fin/asset-check/${id}/gains`, data)
export const removeAssetGain = (id, itemId) => request.delete(`/fin/asset-check/${id}/gains/${itemId}`)
/** 返回盘亏处置的资产数 */
export const finishAssetCheck = (id) => request.post(`/fin/asset-check/${id}/finish`)
export const deleteAssetCheck = (id) => request.delete(`/fin/asset-check/${id}`)

/** 低值易耗品领用 */
export const pageConsumable = (params) => request.get('/fin/consumable', { params })
export const consumableLedger = (params) => request.get('/fin/consumable/ledger', { params })
export const getConsumable = (id) => request.get(`/fin/consumable/${id}`)
export const addConsumable = (data) => request.post('/fin/consumable', data)
export const updateConsumable = (id, data) => request.put(`/fin/consumable/${id}`, data)
export const confirmConsumable = (id) => request.post(`/fin/consumable/${id}/confirm`)
export const deleteConsumable = (id) => request.delete(`/fin/consumable/${id}`)

/** 成本核算 */
export const pageCostRun = (params) => request.get('/fin/cost', { params })
export const materialCosts = (period, params) => request.get(`/fin/cost/${period}/materials`, { params })
export const woCosts = (period, params) => request.get(`/fin/cost/${period}/work-orders`, { params })
/** 成本差异：{ versionId, versionName, costRun, orders, total } */
export const costVariance = (period) => request.get(`/fin/cost/${period}/variance`)
export const costVarianceComponents = (period, woId) => request.get(`/fin/cost/${period}/variance/${woId}`)

/** 标准成本 */
export const pageStdCost = (params) => request.get('/fin/std-cost', { params })
export const getStdCost = (id) => request.get(`/fin/std-cost/${id}`)
/** data：{ name, effectivePeriod, copyFromId, remark }，返回版本 ID */
export const addStdCost = (data) => request.post('/fin/std-cost', data)
export const updateStdCost = (id, data) => request.put(`/fin/std-cost/${id}`, data)
export const deleteStdCost = (id) => request.delete(`/fin/std-cost/${id}`)
/** params：{ current, size, keyword, make } */
export const stdCostItems = (id, params) => request.get(`/fin/std-cost/${id}/items`, { params })
export const stdCostBreakdown = (id, materialId) => request.get(`/fin/std-cost/${id}/items/${materialId}/breakdown`)
/** data：{ materialId, price } */
export const saveStdPrice = (id, data) => request.put(`/fin/std-cost/${id}/items`, data)
export const removeStdPrice = (id, materialId) => request.delete(`/fin/std-cost/${id}/items/${materialId}`)
/** 返回单价为 0 的采购件数 */
export const rollupStdCost = (id) => request.post(`/fin/std-cost/${id}/rollup`)
export const releaseStdCost = (id) => request.post(`/fin/std-cost/${id}/release`)
export const unreleaseStdCost = (id) => request.post(`/fin/std-cost/${id}/unrelease`)
export const runCost = (period) => request.post(`/fin/cost/${period}/run`)
export const undoCost = (period) => request.delete(`/fin/cost/${period}`)

/** 期初余额 */
export const accountOpenings = () => request.get('/fin/opening/accounts')
export const saveAccountOpenings = (items) => request.put('/fin/opening/accounts', { items })
/** startPeriod：尚未保存存货期初时按该启用期间推算期初数量 */
export const stockOpening = (startPeriod) => request.get('/fin/opening/stock', { params: { startPeriod } })
export const saveStockOpening = (data) => request.put('/fin/opening/stock', data)
/** 启用向导：各项期初数据的完成情况 */
export const openingSummary = () => request.get('/fin/opening/summary')
/** 期初库存导入：生成启用期间前一天的期初入库单 */
export const importOpeningStock = (startPeriod, data) => request.post('/fin/opening/stock-in/import', data, { params: { startPeriod } })
/** 期初往来导入：kind 为 AR / AP */
export const importOpeningBills = (kind, data) => request.post(`/fin/opening/bills/${kind}/import`, data)

/** 预算 */
export const listBudget = (params) => request.get('/fin/budget', { params })
export const budgetExecution = (params) => request.get('/fin/budget/execution', { params })
export const addBudget = (data) => request.post('/fin/budget', data)
export const updateBudget = (id, data) => request.put(`/fin/budget/${id}`, data)
export const deleteBudget = (id) => request.delete(`/fin/budget/${ids(id)}`)

/** 坏账核销：data { amount, date, reason }，返回凭证 ID */
export const badDebt = (kind, id, data) => request.post(`/fin/bill/${kind}/${id}/bad-debt`, data)
/** 红字冲销：返回红字凭证 ID */
export const reverseVoucher = (id, date) => request.post(`/fin/voucher/${id}/reverse`, null, { params: { date } })

/** 结账检查：[{ name, level: OK | WARN | ERROR, message }] */
export const closeCheck = (period) => request.get(`/fin/period/${period}/check`)
/** 增值税结转：data { cityRate, eduRate, localRate }，返回 { voucherId, output, input, payable, surcharge } */
export const transferVat = (period, data) => request.post(`/fin/period/${period}/vat`, data)
/** 现金流量表，期间 yyyyMM */
export const cashFlow = (begin, end) => request.get('/fin/report/cash-flow', { params: { begin, end } })

/** 发票：kind = OUTPUT 销项 | INPUT 进项 */
export const pageInvoice = (params) => request.get('/fin/invoice', { params })
export const getInvoice = (id) => request.get(`/fin/invoice/${id}`)
export const invoiceOpenBills = (kind, partnerId) => request.get('/fin/invoice/open-bills', { params: { kind, partnerId } })
export const addInvoice = (data) => request.post('/fin/invoice', data)
export const cancelInvoice = (id) => request.post(`/fin/invoice/${id}/cancel`)
/** 导入数电票 XML 文件（可多个）→ { total, imported, skipped, matched, errors } */
export const importInvoiceXml = (kind, files, autoMatch = true) => {
  const data = new FormData()
  files.forEach((f) => data.append('files', f))
  return request.post('/fin/invoice/import-xml', data, { params: { kind, autoMatch }, timeout: 120000 })
}
/** 导入发票清单（Excel 解析后的行） */
export const importInvoiceRows = (kind, data, autoMatch = true) => request.post('/fin/invoice/import', data, { params: { kind, autoMatch } })
/** 勾稽：items [{ billId, amount }] */
export const matchInvoice = (id, items) => request.post(`/fin/invoice/${id}/match`, { items })
export const unmatchInvoice = (id) => request.post(`/fin/invoice/${id}/unmatch`)
/** 进项认证：period 为空时取消认证 */
export const certifyInvoice = (ids, period) => request.post('/fin/invoice/certify', { ids, period })
/** 未开票收入（OUTPUT）/ 暂估应付（INPUT） */
export const uninvoiced = (kind, asOf) => request.get('/fin/invoice/uninvoiced', { params: { kind, asOf } })

/** 预收 / 预付：kind = RECEIPT | PAYMENT */
export const pageAdvance = (params) => request.get('/fin/advance', { params })
export const getAdvance = (id) => request.get(`/fin/advance/${id}`)
export const addAdvance = (data) => request.post('/fin/advance', data)
/** 冲抵：data { date, items: [{ billId, amount }] } */
export const applyAdvance = (id, data) => request.post(`/fin/advance/${id}/apply`, data)
export const deleteAdvance = (id) => request.delete(`/fin/advance/${id}`)

/** 银行对账 */
export const bankStatements = (params) => request.get('/fin/bank/statement', { params })
export const bankEntries = (params) => request.get('/fin/bank/entries', { params })
/** data { accountId, rows: [{ txnDate, amount, summary, refNo }] }，返回导入条数 */
export const importBankStatements = (data) => request.post('/fin/bank/statement/import', data)
export const autoMatchBank = (params) => request.post('/fin/bank/auto-match', null, { params })
export const matchBank = (id, entryId) => request.post(`/fin/bank/statement/${id}/match/${entryId}`)
export const unmatchBank = (id) => request.post(`/fin/bank/statement/${id}/unmatch`)
export const deleteBankStatements = (id) => request.delete(`/fin/bank/statement/${ids(id)}`)
export const bankReconcile = (params) => request.get('/fin/bank/reconcile', { params })
/** 账户（入账科目）的期初未达账 */
export const bankOpeningItems = (accountId) => request.get('/fin/bank/opening-items', { params: { accountId } })
/** 勾对期初未达账：银行已记企业未记的 targetId 为凭证分录，企业已记银行未记的为对账单流水 */
export const matchBankOpening = (id, targetId) => request.post(`/fin/bank/opening-item/${id}/match/${targetId}`)
export const unmatchBankOpening = (id) => request.post(`/fin/bank/opening-item/${id}/unmatch`)

/** 费用报销 */
export const pageClaim = (params) => request.get('/fin/claim', { params })
export const getClaim = (id) => request.get(`/fin/claim/${id}`)
export const addClaim = (data) => request.post('/fin/claim', data)
export const updateClaim = (id, data) => request.put(`/fin/claim/${id}`, data)
export const deleteClaim = (id) => request.delete(`/fin/claim/${id}`)
/** 返回 { flow, warnings } */
export const submitClaim = (id) => request.post(`/fin/claim/${id}/submit`)
/** 撤销付款（恢复待付款）、退回草稿 */
export const revokeClaimPay = (id) => request.post(`/fin/claim/${id}/revoke-pay`)
export const reopenClaim = (id) => request.post(`/fin/claim/${id}/reopen`)
export const payClaim = (id, data) => request.post(`/fin/claim/${id}/pay`, data)

/** 员工借款 */
export const pageLoan = (params) => request.get('/fin/loan', { params })
export const getLoan = (id) => request.get(`/fin/loan/${id}`)
export const addLoan = (data) => request.post('/fin/loan', data)
export const deleteLoan = (id) => request.delete(`/fin/loan/${id}`)
/** 返回是否进入审批流程 */
export const submitLoan = (id) => request.post(`/fin/loan/${id}/submit`)
/** 撤销付款（恢复待付款）、退回草稿、撤销现金还款 */
export const revokeLoanPay = (id) => request.post(`/fin/loan/${id}/revoke-pay`)
export const reopenLoan = (id) => request.post(`/fin/loan/${id}/reopen`)
export const revokeLoanRepay = (id, repayId) => request.post(`/fin/loan/${id}/repay/${repayId}/revoke`)
export const payLoan = (id, data) => request.post(`/fin/loan/${id}/pay`, data)
/** data { accountId, amount, date } */
export const repayLoan = (id, data) => request.post(`/fin/loan/${id}/repay`, data)

/** 经营分析 */
export const grossMargin = (params) => request.get('/fin/analysis/gross-margin', { params })
export const inventoryCheck = (period) => request.get('/fin/analysis/inventory', { params: { period } })
/** 库龄分析：{ asOf, warehouseId, category, keyword, buckets: '30,60,90' } → { buckets, rows, total } */
export const grossMarginDetail = (params) => request.get('/fin/analysis/gross-margin/detail', { params })
export const saveLedgerNote = (data) => request.put('/fin/partner-statement/note', data)
export const partnerStatement = (params) => request.get('/fin/partner-statement', { params })
export const stockAge = (params) => request.get('/fin/analysis/stock-age', { params })

/** 币种与汇率 */
export const currencies = () => request.get('/fin/currency')
/** 按币种编码新增或修改：{ code, name, symbol, status, sort } */
export const saveCurrency = (data) => request.put('/fin/currency', data)
/** 汇率：{ period?, currency? } → [{ id, currency, period, rate }] */
export const exchangeRates = (params) => request.get('/fin/currency/rate', { params })
/** 某日的记账汇率，未维护时为空 */
export const rateOf = (currency, date) => request.get('/fin/currency/rate/of', { params: { currency, date } })
/** 新增或修改某月汇率：{ currency, period, rate } */
export const saveRate = (data) => request.put('/fin/currency/rate', data)
/** 期末调汇：{ voucherId, reverseVoucherId, lines } */
export const revalue = (period) => request.post(`/fin/currency/revalue/${period}`)

// ---------------------------------------------------------------- 资金管理：票据、账户调拨、资金计划
export const pageNote = (params) => request.get('/fin/note', { params })
export const getNote = (id) => request.get(`/fin/note/${id}`)
export const receiveNote = (data) => request.post('/fin/note/receive', data)
export const issueNote = (data) => request.post('/fin/note/issue', data)
/** action：endorse 背书、discount 贴现、collect 托收、dishonor 拒付、pay 兑付 */
export const noteAction = (id, action, data) => request.post(`/fin/note/${id}/${action}`, data)
export const undoNote = (id) => request.post(`/fin/note/${id}/undo`)
export const deleteNote = (id) => request.delete(`/fin/note/${id}`)

export const pageFundTransfer = (params) => request.get('/fin/fund-transfer', { params })
export const getFundTransfer = (id) => request.get(`/fin/fund-transfer/${id}`)
export const addFundTransfer = (data) => request.post('/fin/fund-transfer', data)
export const deleteFundTransfer = (id) => request.delete(`/fin/fund-transfer/${ids(id)}`)

export const fundPlan = (params) => request.get('/fin/fund-plan', { params })
export const fundPlanEntries = (params) => request.get('/fin/fund-plan/entries', { params })
export const pageFundPlanItem = (params) => request.get('/fin/fund-plan/items', { params })
export const addFundPlanItem = (data) => request.post('/fin/fund-plan/items', data)
export const updateFundPlanItem = (id, data) => request.put(`/fin/fund-plan/items/${id}`, data)
export const deleteFundPlanItem = (id) => request.delete(`/fin/fund-plan/items/${ids(id)}`)

/** 供应商对账单 */
export const pageStatement = (params) => request.get('/fin/statement', { params })
export const getStatement = (id) => request.get(`/fin/statement/${id}`)
/** 生成：data { supplierId, beginDate, endDate, remark } */
export const generateStatement = (data) => request.post('/fin/statement', data)
export const sendStatement = (id) => request.post(`/fin/statement/${id}/send`)
export const deleteStatement = (id) => request.delete(`/fin/statement/${id}`)

/** 客户对账单（issue #134） */
export const pageCustomerStatement = (params) => request.get('/fin/customer-statement', { params })
export const getCustomerStatement = (id) => request.get(`/fin/customer-statement/${id}`)
/** 明细：params { current, size }，不传 size 时返回全部（打印、导出） */
export const customerStatementLines = (id, params) => request.get(`/fin/customer-statement/${id}/lines`, { params })
/** 生成：data { customerId, beginDate, endDate, remark } */
export const generateCustomerStatement = (data) => request.post('/fin/customer-statement', data)
export const sendCustomerStatement = (id) => request.post(`/fin/customer-statement/${id}/send`)
/** 登记客户签回的结果：data { agree, remark } */
export const registerCustomerStatement = (id, data) => request.post(`/fin/customer-statement/${id}/confirm`, data)
export const deleteCustomerStatement = (id) => request.delete(`/fin/customer-statement/${id}`)

/** 凭证科目设置：[{ role, group, label, dimension, dictType, defaultCode, dimensionDefaults, accountId, items }] */
export const accountRules = () => request.get('/fin/account-rule')
/** 保存一个用途的设置：{ accountId, items: { 维度取值: 科目ID } }，为空的使用预置科目 */
export const saveAccountRule = (role, data) => request.put(`/fin/account-rule/${role}`, data)

/** 出纳：日记账 { accountId?, begin, end, posted } → [{ type, entryDate, voucherNo, summary, counterAccounts, debit, credit, balance }] */
export const cashJournal = (params) => request.get('/fin/cashier/journal', { params })
/** 资金日报 { begin, end, posted } → { rows, total } */
export const cashDaily = (params) => request.get('/fin/cashier/daily', { params })
/** 未生成凭证的收付款 → { RECEIPT: { count, amount }, PAYMENT: {...} } */
export const cashUnvouchered = () => request.get('/fin/cashier/unvouchered')
/** 核对总账 { begin, end } → [{ name, accountCode, journalOpen/Debit/Credit/Close, ledgerOpen/Debit/Credit/Close, difference, unposted, openingDifference, unvoucheredCount, unvoucheredAmount, matched }] */
export const cashCheck = (params) => request.get('/fin/cashier/check', { params })

/** 资金账户 */
export const listCashAccount = () => request.get('/fin/cash-account')
/** 单据的账户下拉（登录即可访问）：[{ id, name, type, accountId（入账科目，单据中保存的值）, accountCode, accountName, status, usable }] */
export const cashAccountOptions = () => request.get('/fin/cash-account/options')
export const addCashAccount = (data) => request.post('/fin/cash-account', data)
export const updateCashAccount = (id, data) => request.put(`/fin/cash-account/${id}`, data)
export const changeCashAccountStatus = (id, status) => request.put(`/fin/cash-account/${id}/status`, { status })
export const deleteCashAccount = (id) => request.delete(`/fin/cash-account/${ids(id)}`)
/** 期初平衡检查 → { journalOpening, statementOpening, bankIn, bankOut, bookIn, bookOut, adjustedBook, adjustedBank, balanced, ledgerBalance } */
export const cashAccountOpeningCheck = (id) => request.get(`/fin/cash-account/${id}/opening-check`)
/** 科目在日期之前的账面余额（参考日记账期初） */
export const cashAccountLedgerBalance = (accountId, date) => request.get('/fin/cash-account/ledger-balance', { params: { accountId, date } })
export const cashAccountOpeningItems = (id) => request.get(`/fin/cash-account/${id}/opening-items`)
export const addCashAccountOpeningItem = (id, data) => request.post(`/fin/cash-account/${id}/opening-items`, data)
export const deleteCashAccountOpeningItem = (itemId) => request.delete(`/fin/cash-account/opening-items/${itemId}`)

/** 销售提成：规则 */
export const commissionRules = () => request.get('/fin/commission/rule')
export const addCommissionRule = (data) => request.post('/fin/commission/rule', data)
export const updateCommissionRule = (id, data) => request.put(`/fin/commission/rule/${id}`, data)
export const deleteCommissionRule = (id) => request.delete(`/fin/commission/rule/${id}`)
/** 提成表：period → { id, period, status, totalAmount, lines }，没有计算时为 null */
export const commissionSheet = (period) => request.get(`/fin/commission/${period}`)
export const generateCommission = (period) => request.post(`/fin/commission/${period}/generate`)
export const adjustCommission = (lineId, data) => request.put(`/fin/commission/line/${lineId}`, data)
export const confirmCommission = (period) => request.post(`/fin/commission/${period}/confirm`)
export const unconfirmCommission = (period) => request.post(`/fin/commission/${period}/unconfirm`)

// 冲账单
export const pageOffset = (params) => request.get('/fin/offset', { params })
export const getOffset = (id) => request.get(`/fin/offset/${id}`)
export const addOffset = (data) => request.post('/fin/offset', data)
export const updateOffset = (id, data) => request.put(`/fin/offset/${id}`, data)
export const deleteOffset = (id) => request.delete(`/fin/offset/${ids(id)}`)
export const reviewOffset = (id) => request.post(`/fin/offset/${id}/review`)
export const cancelReviewOffset = (id) => request.post(`/fin/offset/${id}/cancel-review`)

/**
 * 应收应付对冲（issue #95）：关联的客户与供应商之间用应付抵减应收。
 * 候选：{ supplierId, supplierCode, supplierName, receivables, payables }（两边未核销的本位币单据）；
 * 新增：{ customerId, nettingDate, remark, items: [{ billId, amount }] }，应收合计须等于应付合计
 */
export const pageNetting = (params) => request.get('/fin/netting', { params })
export const getNetting = (id) => request.get(`/fin/netting/${id}`)
export const nettingCandidates = (customerId) => request.get('/fin/netting/candidates', { params: { customerId } })
export const addNetting = (data) => request.post('/fin/netting', data)
export const deleteNetting = (id) => request.delete(`/fin/netting/${ids(id)}`)

// ---------------------------------------------------------------- 其他收支（其他收入单、费用支出单、收支类别）
export const listIoCategory = (params) => request.get('/fin/io/category', { params })
export const addIoCategory = (data) => request.post('/fin/io/category', data)
export const updateIoCategory = (id, data) => request.put(`/fin/io/category/${id}`, data)
export const deleteIoCategory = (id) => request.delete(`/fin/io/category/${ids(id)}`)
export const pageIo = (params) => request.get('/fin/io', { params })
export const getIo = (id) => request.get(`/fin/io/${id}`)
export const addIo = (data) => request.post('/fin/io', data)
export const updateIo = (id, data) => request.put(`/fin/io/${id}`, data)
export const deleteIo = (id) => request.delete(`/fin/io/${ids(id)}`)
export const confirmIo = (id) => request.post(`/fin/io/${id}/confirm`)
export const cancelConfirmIo = (id) => request.post(`/fin/io/${id}/cancel-confirm`)
export const ioSummary = (params) => request.get('/fin/io/summary', { params })
export const pageIoLines = (params) => request.get('/fin/io/lines', { params })
