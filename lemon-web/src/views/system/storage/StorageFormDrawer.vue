<template>
  <FormDrawer :drawer="drawer" :create-title="$t('system.storage.add')" :edit-title="$t('system.storage.edit')" width="min(720px, 100vw)">
    <a-form ref="formRef" :model="form" :rules="rules" layout="vertical">
      <a-row :gutter="16">
        <a-col :xs="24" :sm="12">
          <a-form-item :label="$t('system.storage.name')" name="name">
            <a-input v-model:value="form.name" :maxlength="64" />
          </a-form-item>
        </a-col>
        <a-col :xs="24" :sm="12">
          <a-form-item :label="$t('system.storage.vendor')" name="vendor">
            <a-select v-model:value="form.vendor" :options="vendorOptions" @change="onVendorChange" />
          </a-form-item>
        </a-col>
        <a-col :span="24">
          <a-alert v-if="form.vendor" type="info" show-icon :message="$t(`system.storage.vendorHints.${form.vendor}`)" class="hint" />
        </a-col>
        <a-col :xs="24" :sm="16">
          <a-form-item :label="$t('system.storage.endpoint')" name="endpoint">
            <a-input v-model:value="form.endpoint" :maxlength="255" placeholder="https://" />
          </a-form-item>
        </a-col>
        <a-col :xs="24" :sm="8">
          <a-form-item :label="$t('system.storage.region')" name="region">
            <a-input v-model:value="form.region" :maxlength="64" :placeholder="$t('system.storage.regionPh')" @change="onRegionChange" />
          </a-form-item>
        </a-col>
        <a-col :xs="24" :sm="12">
          <a-form-item :label="$t('system.storage.bucket')" name="bucket">
            <a-input v-model:value="form.bucket" :maxlength="128" />
          </a-form-item>
        </a-col>
        <a-col :xs="24" :sm="12">
          <a-form-item :label="$t('system.storage.pathStyle')" name="pathStyle">
            <a-select v-model:value="form.pathStyle" :options="pathStyleOptions" />
          </a-form-item>
        </a-col>
        <a-col :xs="24" :sm="12">
          <a-form-item :label="$t('system.storage.accessKey')" name="accessKey">
            <a-input v-model:value="form.accessKey" :maxlength="128" autocomplete="off" />
          </a-form-item>
        </a-col>
        <a-col :xs="24" :sm="12">
          <a-form-item :label="$t('system.storage.secretKey')" name="secretKey">
            <a-input-password
              v-model:value="form.secretKey"
              :maxlength="512"
              autocomplete="new-password"
              :placeholder="isEdit ? $t('system.storage.secretKeyKeep', { mask: secretKeyMask || '******' }) : ''"
            />
          </a-form-item>
        </a-col>
        <a-col :span="24">
          <a-form-item :label="$t('system.storage.publicDomain')" name="publicDomain" :extra="$t('system.storage.publicDomainHint')">
            <a-input v-model:value="form.publicDomain" :maxlength="100" :placeholder="$t('system.storage.publicDomainPh')" allow-clear />
          </a-form-item>
        </a-col>
        <a-col :xs="24" :sm="12">
          <a-form-item
            :label="$t('system.storage.pathPrefix')"
            name="pathPrefix"
            :extra="used ? $t('system.storage.pathPrefixLocked') : $t('system.storage.pathPrefixHint')"
          >
            <a-input v-model:value="form.pathPrefix" :maxlength="50" :disabled="used" :placeholder="$t('system.storage.pathPrefixPh')" allow-clear />
          </a-form-item>
        </a-col>
        <a-col :xs="24" :sm="12">
          <a-form-item :label="$t('common.field.remark')" name="remark">
            <a-input v-model:value="form.remark" :maxlength="255" />
          </a-form-item>
        </a-col>
      </a-row>
    </a-form>
    <template #actions="{ saving, loading }">
      <a-button :loading="testing" :disabled="loading" @click="test">
        <template #icon><ApiOutlined /></template>{{ $t('system.storage.test') }}
      </a-button>
      <a-button type="primary" :loading="saving" :disabled="loading" @click="drawer.submit">{{ $t('common.action.save') }}</a-button>
    </template>
  </FormDrawer>
</template>

<script setup>
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { message } from 'ant-design-vue'
import { ApiOutlined } from '@ant-design/icons-vue'
import FormDrawer from '@/components/FormDrawer.vue'
import { useFormDrawer } from '@/composables/useFormDrawer'
import { addStorage, getStorage, testStorage, updateStorage } from '@/api/system/storage'
import { StorageVendor } from '@/constants/enums'
import { VENDOR_PRESETS, presetEndpoint } from './vendors'

const emit = defineEmits(['saved'])
const { t } = useI18n()

const vendorOptions = Object.values(StorageVendor).map((v) => ({ value: v, label: t(`system.storage.vendors.${v}`) }))
const pathStyleOptions = [
  { value: false, label: t('system.storage.pathStyleFalse') },
  { value: true, label: t('system.storage.pathStyleTrue') }
]

const secretKeyMask = ref('')
const used = ref(false)

function emptyForm() {
  const vendor = StorageVendor.ALIYUN_OSS
  const preset = VENDOR_PRESETS[vendor]
  return {
    id: undefined,
    name: '',
    vendor,
    endpoint: presetEndpoint(vendor, preset.region),
    region: preset.region,
    bucket: '',
    accessKey: '',
    secretKey: '',
    pathStyle: preset.pathStyle,
    publicDomain: '',
    pathPrefix: '',
    remark: ''
  }
}

const drawer = useFormDrawer({
  emptyForm,
  fetch: async (record) => {
    const d = await getStorage(record.id)
    secretKeyMask.value = d.secretKeyMask || ''
    used.value = !!d.used
    lastRegion = d.region || ''
    return { ...emptyForm(), ...d, secretKey: '' }
  },
  create: addStorage,
  update: updateStorage,
  toPayload: (f) => payload(f),
  onSuccess: () => emit('saved')
})
const { formRef, form } = drawer
const isEdit = computed(() => form.value.id != null)

function payload(f) {
  const { name, vendor, endpoint, region, bucket, accessKey, secretKey, pathStyle, publicDomain, pathPrefix, remark } = f
  return { name, vendor, endpoint, region, bucket, accessKey, secretKey: secretKey || undefined, pathStyle, publicDomain, pathPrefix, remark }
}

const required = (key) => [{ required: true, whitespace: true, message: t('common.placeholder.inputName', { name: t(key) }) }]
const rules = computed(() => ({
  name: required('system.storage.name'),
  vendor: [{ required: true, message: t('common.placeholder.selectName', { name: t('system.storage.vendor') }) }],
  endpoint: required('system.storage.endpoint'),
  bucket: required('system.storage.bucket'),
  accessKey: required('system.storage.accessKey'),
  secretKey: isEdit.value ? [] : required('system.storage.secretKey')
}))

/** 选择服务商：带出服务地址格式、示例区域和访问风格 */
function onVendorChange(vendor) {
  const preset = VENDOR_PRESETS[vendor]
  if (!preset) return
  form.value.region = preset.region
  form.value.endpoint = presetEndpoint(vendor, preset.region)
  form.value.pathStyle = preset.pathStyle
  lastRegion = preset.region
}

/** 修改区域：服务地址仍是预设格式时跟着改 */
let lastRegion = ''
function onRegionChange() {
  const f = form.value
  const previous = presetEndpoint(f.vendor, lastRegion || VENDOR_PRESETS[f.vendor]?.region)
  if (previous && (f.endpoint === previous || !f.endpoint)) f.endpoint = presetEndpoint(f.vendor, f.region)
  lastRegion = f.region
}

const testing = ref(false)
async function test() {
  await formRef.value.validate()
  testing.value = true
  try {
    await testStorage(payload(form.value), form.value.id)
    message.success(t('system.storage.testOk'))
  } finally {
    testing.value = false
  }
}

function open(record) {
  secretKeyMask.value = ''
  used.value = false
  lastRegion = ''
  return record ? drawer.openEdit(record) : drawer.openCreate()
}

defineExpose({ open })
</script>

<style scoped>
.hint {
  margin-bottom: 16px;
}
</style>
