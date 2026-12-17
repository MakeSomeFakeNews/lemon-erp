<template>
  <div v-for="n in panel?.byLine.get(lineId)" :key="n.id" class="line-note">
    {{ n.content }}
    <a v-if="n.editable" @click="panel.openLine(lineId, n)">{{ $t('common.action.edit') }}</a>
  </div>
  <a v-if="panel?.canAdd" @click="panel.openLine(lineId)">{{ $t('scm.docNote.add') }}</a>
</template>

<script setup>
defineProps({ panel: Object, lineId: { type: Number, required: true } })
</script>

<style scoped>
.line-note {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  margin-bottom: 4px;
}
</style>
