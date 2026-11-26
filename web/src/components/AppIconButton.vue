<script setup>
defineProps({
  label: { type: String, required: true },
  active: { type: Boolean, default: false },
  danger: { type: Boolean, default: false },
  disabled: { type: Boolean, default: false }
})
defineEmits(['click'])
</script>

<template>
  <button
    type="button"
    class="app-icon-button"
    :class="{ active, danger }"
    :disabled="disabled"
    :aria-label="label"
    :aria-pressed="active ? 'true' : undefined"
    :title="label"
    @click="$emit('click', $event)"
  >
    <slot />
  </button>
</template>
