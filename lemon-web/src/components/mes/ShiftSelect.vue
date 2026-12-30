<template>
  <a-select :value="value ?? undefined" :options="options" :placeholder="placeholder" :allow-clear="allowClear" class="shift" @update:value="(v) => emit('update:value', v ?? null)" />
</template>

<script setup>
import { computed } from 'vue'

/** 选择班次：shifts 为可选的班次（工作中心勾选的） */
const props = defineProps({
  value: Number,
  shifts: { type: Array, default: () => [] },
  placeholder: String,
  allowClear: { type: Boolean, default: true }
})
const emit = defineEmits(['update:value'])
const options = computed(() => props.shifts.map((s) => ({ value: s.id, label: `${s.name} ${s.startTime}-${s.endTime}` })))
</script>

<style scoped>
.shift {
  width: 100%;
}
</style>
