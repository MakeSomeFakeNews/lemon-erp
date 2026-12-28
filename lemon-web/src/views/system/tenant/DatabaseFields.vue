<template>
  <a-col :xs="24" :sm="12">
    <a-form-item :label="$t('system.tenant.dbName')" :name="[...path, 'name']" :rules="nameRules" :extra="$t('system.tenant.dbNameTip')">
      <a-input v-model:value="model.name" :maxlength="63" placeholder="lemon_tenant_a" />
    </a-form-item>
  </a-col>
  <a-col :xs="16" :sm="8">
    <a-form-item :label="$t('system.tenant.dbHost')" :name="[...path, 'host']">
      <a-input v-model:value="model.host" :maxlength="255" :placeholder="$t('system.tenant.dbSameAsPlatform')" />
    </a-form-item>
  </a-col>
  <a-col :xs="8" :sm="4">
    <a-form-item :label="$t('system.tenant.dbPort')" :name="[...path, 'port']">
      <a-input-number v-model:value="model.port" :min="1" :max="65535" :precision="0" :disabled="!model.host" class="full" />
    </a-form-item>
  </a-col>
  <a-col :xs="24" :sm="12">
    <a-form-item :label="$t('system.tenant.dbUsername')" :name="[...path, 'username']">
      <a-input v-model:value="model.username" :maxlength="64" :placeholder="$t('system.tenant.dbSameAsPlatform')" autocomplete="off" />
    </a-form-item>
  </a-col>
  <a-col :xs="24" :sm="12">
    <a-form-item :label="$t('system.tenant.dbPassword')" :name="[...path, 'password']">
      <a-input-password
        v-model:value="model.password"
        :maxlength="128"
        :disabled="!model.username"
        :placeholder="saved ? $t('system.tenant.dbPasswordKeep') : ''"
        autocomplete="new-password"
      />
    </a-form-item>
  </a-col>
</template>

<script setup>
import { useI18n } from 'vue-i18n'

defineProps({
  /** 连接信息（直接修改其中的字段） */
  model: { type: Object, required: true },
  /** 在表单数据中的路径 */
  path: { type: Array, default: () => [] },
  /** 已保存过密码，为空表示不修改 */
  saved: { type: Boolean, default: false }
})

const { t } = useI18n()
const nameRules = [
  { required: true, whitespace: true, message: t('system.tenant.inputDbName') },
  { pattern: /^[A-Za-z0-9_][A-Za-z0-9_-]*$/, message: t('system.tenant.dbNameFormat') }
]
</script>

<style scoped>
.full {
  width: 100%;
}
</style>
