import request from '@/utils/request'

export const getProfile = () => request.get('/profile')
export const updateProfile = (data) => request.put('/profile', data)
export const updatePassword = (data) => request.put('/profile/password', data)
/** 头像上传地址（a-upload 直传） */
export const AVATAR_UPLOAD_URL = '/api/profile/avatar'
/** 保存当前用户的界面设置（主题、布局等，见 utils/uiSettings.js）；读取随登录后的 /auth/info（uiSettings）返回 */
export const saveUiSettings = (data) => request.put('/profile/settings/ui', data)
/** 当前用户的某项个人设置（没有保存过时为 null）、保存（整体替换） */
export const getUserSetting = (key) => request.get(`/profile/settings/${key}`)
export const saveUserSetting = (key, data) => request.put(`/profile/settings/${key}`, data)
/** 列表设置（隐藏列、列宽、列顺序、自定义视图，见 utils/tableSettings.js）：全部页面一次读取，按页面保存 / 删除 */
export const TABLE_SETTINGS_URL = '/profile/table-settings'
export const getTableSettings = () => request.get(TABLE_SETTINGS_URL)
export const saveTableSetting = (page, data) => request.put(`${TABLE_SETTINGS_URL}/${page}`, data)
export const deleteTableSetting = (page) => request.delete(`${TABLE_SETTINGS_URL}/${page}`)
