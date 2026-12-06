import request from '@/utils/request'

/** 企业信息：{ name, taxNo, legalPerson, address, phone, bankName, bankAccount, taxpayerType, accountingStandard, fallbackName } */
export const getCompany = () => request.get('/system/company')
/** 保存企业信息，返回保存后的企业信息 */
export const saveCompany = (data) => request.put('/system/company', data)
/** 能否切换会计制度：{ allowed, reason } */
export const checkStandard = (standard) => request.get('/system/company/standard-check', { params: { standard } })
