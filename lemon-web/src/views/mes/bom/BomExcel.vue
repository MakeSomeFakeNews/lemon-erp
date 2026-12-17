<template>
  <a-button :loading="exporting" @click="download">{{ t('mes.bom.exportItems') }}</a-button>
  <a-button v-if="canEdit || user.hasPerm('mes:bom:add')" @click="open">{{ t('mes.bom.importItems') }}</a-button>
  <ImportModal v-model:open="visible" :title="t('mes.bom.sheet')" :columns="columns" :importer="upload" @success="done">
    <template #extra>
      <a-alert :message="t('mes.bom.importHint')" type="warning" show-icon />
      <a-space v-if="canEdit" wrap>
        <a-checkbox v-model:checked="merge" @change="allowDelete = false">{{ t('mes.bom.merge') }}</a-checkbox>
        <a-checkbox v-model:checked="allowDelete" :disabled="!merge">{{ t('mes.bom.allowDelete') }}</a-checkbox>
      </a-space>
    </template>
  </ImportModal>
</template>

<script setup>
import { ref } from 'vue'
import { message } from 'ant-design-vue'
import ImportModal from '@/components/ImportModal.vue'
import { useUserStore } from '@/store/user'
import { t } from '@/locales'
import { writeExcel } from '@/utils/excel'
import { bomComponents, importBomItems, pageBom } from '@/api/mes/base'

const props = defineProps({ query: { type: Object, required: true } })
const emit = defineEmits(['success'])
const user = useUserStore()
const canEdit = user.hasPerm('mes:bom:edit')
const visible = ref(false)
const exporting = ref(false)
const merge = ref(false)
const allowDelete = ref(false)
const columns = [
  { key: 'productCode', title: t('mes.bom.productCodeExcel'), required: true, width: 22 },
  { key: 'version', title: t('mes.bom.versionNo'), required: true },
  { key: 'componentCode', title: t('mes.bom.partCodeExcel'), required: true, width: 22 },
  { key: 'qty', title: t('mes.bom.unitQtyExcel'), type: 'number', width: 18 },
  { key: 'lossRate', title: t('mes.bom.lossRate') + ' (%)', type: 'number' },
  { key: 'refDes', title: t('mes.bom.refDes'), width: 24 },
  { key: 'remark', title: t('common.field.remark'), width: 30 },
  { key: 'remove', title: t('mes.bom.removeExcel'), type: 'bool', width: 20 }
]

function open() {
  merge.value = false
  allowDelete.value = false
  visible.value = true
}
function done() {
  visible.value = false
  emit('success')
}
function upload({ rows }) {
  const data = rows.map(({ rowNum, data }) => ({ rowNum, data: { ...data, remove: data.remove === 1 } }))
  return importBomItems({ rows: data }, { merge: merge.value, allowDelete: merge.value && allowDelete.value })
}

async function download() {
  exporting.value = true
  const params = { ...props.query, size: 100 }
  try {
    const rows = []
    for (let current = 1; ; current++) {
      const { records, total } = await pageBom({ ...params, current })
      if (!records.length) break
      if (rows.length + records.reduce((sum, b) => sum + b.itemCount, 0) > 2000) {
        message.warning(t('mes.bom.exportLimit'))
        return
      }
      const details = await bomComponents(records.map((b) => b.id))
      for (const b of records) {
        for (const i of details[b.id] || []) {
          rows.push([b.materialCode, b.version, i.materialCode, i.qty, i.lossRate, i.refDes, i.remark, ''])
        }
      }
      if (current * params.size >= total) break
    }
    if (!rows.length) return message.warning(t('common.msg.noData'))
    await writeExcel(t('mes.bom.sheet'), columns, rows)
  } finally {
    exporting.value = false
  }
}
</script>
