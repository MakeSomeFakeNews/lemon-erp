<template>
  <div class="progress">
    <a-spin />
    <div>
      <div>{{ $t(`system.tenant.migrationStatus.${state.status}`) }}</div>
      <div v-if="state.table" class="detail">
        {{ state.rows ? $t('system.tenant.migrateRows', { table: state.table, rows: state.rows }) : state.table }}
      </div>
    </div>
  </div>
</template>

<script setup>
defineProps({
  /** { status, table, rows } */
  state: { type: Object, required: true }
})
</script>

<style scoped>
.progress {
  display: flex;
  align-items: center;
  gap: 16px;
  min-height: 72px;
}
.detail {
  color: var(--app-text-3);
  font-size: 12px;
}
</style>
