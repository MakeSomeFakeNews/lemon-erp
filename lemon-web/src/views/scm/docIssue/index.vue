<template>
  <div class="table-page">
    <a-card v-show="showSearch" :bordered="false" class="page-card">
      <SearchForm :model="query" @search="search" @reset="resetQuery">
        <a-form-item :label="$t('common.field.keyword')" name="keyword">
          <a-input v-model:value="query.keyword" :placeholder="$t('scm.docNote.keywordPlaceholder')" allow-clear />
        </a-form-item>
        <a-form-item :label="$t('scm.docNote.issueType')" name="issueType">
          <a-select v-model:value="query.issueType" :placeholder="$t('common.placeholder.all')" allow-clear :options="toOptions(dict.scm_doc_issue_type)" />
        </a-form-item>
        <a-form-item :label="$t('common.field.status')" name="status">
          <a-select v-model:value="query.status" :placeholder="$t('common.placeholder.all')" allow-clear :options="toOptions(dict.scm_doc_issue_status)" />
        </a-form-item>
        <a-form-item :label="$t('scm.docNote.bizType')" name="bizType">
          <a-select v-model:value="query.bizType" :placeholder="$t('common.placeholder.all')" allow-clear :options="typeOptions" />
        </a-form-item>
        <a-form-item :label="$t('scm.docNote.mine')" name="mine">
          <a-radio-group v-model:value="query.mine" button-style="solid" size="small">
            <a-radio-button value="">{{ $t('scm.docNote.mineAll') }}</a-radio-button>
            <a-radio-button :value="DocIssueMine.ASSIGNED">{{ $t('scm.docNote.mineAssigned') }}</a-radio-button>
            <a-radio-button :value="DocIssueMine.CREATED">{{ $t('scm.docNote.mineCreated') }}</a-radio-button>
          </a-radio-group>
        </a-form-item>
        <a-form-item name="active">
          <a-checkbox v-model:checked="query.active">{{ $t('scm.docNote.activeOnly') }}</a-checkbox>
        </a-form-item>
      </SearchForm>
    </a-card>

    <a-card :bordered="false" class="page-card table-card">
      <TableToolbar
        :exporter="exportAll"
        v-model:size="size"
        v-model:checked="checked"
        v-model:show-search="showSearch"
        :columns="columns"
        @refresh="load"
      />
      <a-table
        row-key="id"
        :size="size"
        :columns="visibleColumns"
        :data-source="list"
        :loading="loading"
        :pagination="pagination"
        :scroll="{ x: scrollX, y: '100%' }"
        @change="onTableChange"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'issueType'"><DictTag type="scm_doc_issue_type" :value="record.issueType" /></template>
          <template v-else-if="column.key === 'status'"><DictTag type="scm_doc_issue_status" :value="record.status" /></template>
          <template v-else-if="column.key === 'content'">
            <a class="content" @click="detailRef.open(record.id)">{{ record.content }}</a>
            <div v-if="record.materialId" class="sub-text">{{ materialLabel(record) }}</div>
          </template>
          <template v-else-if="column.key === 'doc'">{{ docLabel(record) }}</template>
          <template v-else-if="column.key === 'assignee'">{{ record.assigneeName || $t('scm.docNote.unassigned') }}</template>
          <template v-else-if="column.key === 'created'">
            <div>{{ record.createByName || '-' }}</div>
            <div class="sub-text">{{ record.createTime }}</div>
          </template>
          <template v-else-if="column.key === 'action'">
            <TableActions :actions="[{ type: 'view', label: $t('scm.docNote.handle'), onClick: () => detailRef.open(record.id) }]" />
          </template>
        </template>
      </a-table>
    </a-card>
    <DocIssueDetail ref="detailRef" @changed="load" />
  </div>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { useRoute } from 'vue-router'
import { useI18n } from 'vue-i18n'
import DictTag from '@/components/DictTag.vue'
import SearchForm from '@/components/SearchForm.vue'
import TableToolbar from '@/components/TableToolbar.vue'
import TableActions from '@/components/common/TableActions.vue'
import { actionColumn } from '@/components/common/tableActions'
import DocIssueDetail from '@/components/scm/DocIssueDetail.vue'
import { DOC_NOTE_TYPES, docLabel, materialLabel } from '@/components/scm/docNote'
import { pageDocIssue } from '@/api/scm/docNote'
import { useColumns } from '@/composables/useColumns'
import { useDict } from '@/composables/useDict'
import { useTable } from '@/composables/useTable'
import { toOptions } from '@/utils/dict'
import { DocIssueMine } from '@/constants/enums'

/**
 * 待处理事项：单据备注中登记的事项（待维修、待补发、暂缓发货等），按单据的数据权限查看；
 * 「我负责的 / 我登记的」只按负责人、登记人过滤（首页待办链接 ?mine=ASSIGNED / CREATED）
 */
const { t } = useI18n()
const route = useRoute()
const dict = useDict('scm_doc_issue_type', 'scm_doc_issue_status')
const typeOptions = DOC_NOTE_TYPES.map((v) => ({ value: v, label: t(`scm.docNote.type.${v}`) }))

const columns = [
  { title: t('scm.docNote.issueType'), key: 'issueType', dataIndex: 'issueType', width: 110, dict: 'scm_doc_issue_type' },
  { title: t('common.field.status'), key: 'status', dataIndex: 'status', width: 100, dict: 'scm_doc_issue_status' },
  { title: t('scm.docNote.content'), key: 'content', dataIndex: 'content', width: 300 },
  { title: t('scm.docNote.partner'), dataIndex: 'partnerName', width: 180, ellipsis: true },
  { title: t('scm.docNote.doc'), key: 'doc', width: 190 },
  { title: t('scm.docNote.assignee'), key: 'assignee', dataIndex: 'assigneeName', width: 110 },
  { title: t('scm.docNote.creator'), key: 'created', dataIndex: 'createByName', width: 160 },
  { title: t('scm.docNote.finishTime'), dataIndex: 'finishTime', width: 160 },
  actionColumn(1, [t('scm.docNote.handle')])
]
const { checked, visibleColumns, scrollX } = useColumns(columns, 'scm-doc-issue')
const showSearch = ref(true)
const detailRef = ref()

const emptyQuery = () => ({ keyword: undefined, issueType: undefined, status: undefined, bizType: undefined, mine: '', active: true })
const query = reactive(emptyQuery())
const { list, loading, size, pagination, load, search, onTableChange, exportAll } = useTable(pageDocIssue, query, {
  params: (q) => ({ ...q, mine: q.mine || undefined, active: q.status || !q.active ? undefined : true })
})

function resetQuery() {
  Object.assign(query, emptyQuery())
  search()
}

onMounted(() => {
  // 首页待办「我负责的 / 我登记的待处理事项」
  if (Object.values(DocIssueMine).includes(route.query.mine)) query.mine = route.query.mine
  load()
})
</script>

<style scoped>
.content {
  white-space: pre-wrap;
  word-break: break-all;
}
</style>
