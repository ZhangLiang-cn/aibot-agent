<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { Check, ChevronDown, Search } from 'lucide-vue-next'
const props = defineProps({ modelValue: { default: null }, options: { type: Array, default: () => [] }, placeholder: { type: String, default: '请选择' }, disabled: { type: Boolean, default: false }, searchable: { type: Boolean, default: false }, size: { type: String, default: 'md' }, ariaLabel: { type: String, default: '选择选项' }, testId: { type: String, default: '' } })
const emit = defineEmits(['update:modelValue', 'change', 'open', 'close'])
const root = ref(null), searchInput = ref(null), open = ref(false), query = ref(''), activeIndex = ref(0)
const selectedOption = computed(() => props.options.find(option => Object.is(option.value, props.modelValue)) || null)
const filteredOptions = computed(() => { const term = query.value.trim().toLocaleLowerCase(); return term ? props.options.filter(option => [option.label, option.description, option.group].filter(Boolean).join(' ').toLocaleLowerCase().includes(term)) : props.options })
function closeMenu() { if (!open.value) return; open.value = false; query.value = ''; emit('close') }
function openMenu() { if (props.disabled || open.value) return; open.value = true; activeIndex.value = Math.max(0, filteredOptions.value.findIndex(option => Object.is(option.value, props.modelValue))); emit('open'); if (props.searchable) nextTick(() => searchInput.value?.focus()) }
function toggleMenu() { if (open.value) closeMenu(); else openMenu() }
function chooseOption(option) { if (!option || option.disabled) return; emit('update:modelValue', option.value); emit('change', option.value, option); closeMenu() }
function onKeydown(event) { if (event.key === 'Escape' && open.value) { event.preventDefault(); closeMenu(); return } if (event.key === 'ArrowDown') { event.preventDefault(); if (!open.value) openMenu(); else activeIndex.value = Math.min(filteredOptions.value.length - 1, activeIndex.value + 1); return } if (event.key === 'ArrowUp' && open.value) { event.preventDefault(); activeIndex.value = Math.max(0, activeIndex.value - 1); return } if (event.key === 'Enter') { if (!open.value) { event.preventDefault(); openMenu() } else if (filteredOptions.value[activeIndex.value]) { event.preventDefault(); chooseOption(filteredOptions.value[activeIndex.value]) } } }
function onDocumentPointerDown(event) { if (root.value && !root.value.contains(event.target)) closeMenu() }
watch(query, () => { activeIndex.value = 0 })
watch(open, isOpen => { if (isOpen && props.searchable) nextTick(() => searchInput.value?.focus()) })
onMounted(() => document.addEventListener('pointerdown', onDocumentPointerDown))
onBeforeUnmount(() => document.removeEventListener('pointerdown', onDocumentPointerDown))
</script>
<template>
 <div ref="root" class="app-select" :class="['app-select-' + size, { 'is-open': open, 'is-disabled': disabled }]" :data-testid="testId || undefined" @keydown="onKeydown">
  <button type="button" class="app-select-trigger" :disabled="disabled" :aria-label="ariaLabel" aria-haspopup="listbox" :aria-expanded="open ? 'true' : 'false'" @click="toggleMenu"><span class="app-select-value" :class="{ placeholder: !selectedOption }">{{ selectedOption?.label || placeholder }}</span><ChevronDown class="app-select-chevron" :size="size === 'sm' ? 14 : 16"/></button>
  <transition name="select-pop"><div v-if="open" class="app-select-menu" :data-testid="testId ? testId + '-menu' : undefined" role="listbox" :aria-label="ariaLabel">
   <div v-if="searchable" class="app-select-search"><Search :size="15"/><input ref="searchInput" v-model="query" type="search" placeholder="搜索选项..." :aria-label="'搜索' + ariaLabel"/></div>
   <div class="app-select-options"><template v-for="(option, index) in filteredOptions" :key="String(option.value)">
    <div v-if="option.group && (index === 0 || filteredOptions[index - 1]?.group !== option.group)" class="app-select-group">{{ option.group }}</div>
    <button type="button" role="option" class="app-select-option" :class="{ selected: Object.is(option.value, modelValue), active: index === activeIndex }" :aria-selected="Object.is(option.value, modelValue) ? 'true' : 'false'" :disabled="option.disabled" @click="chooseOption(option)"><span class="app-select-option-copy"><strong>{{ option.label }}</strong><small v-if="option.description">{{ option.description }}</small></span><Check v-if="Object.is(option.value, modelValue)" class="app-select-check" :size="16"/></button>
   </template><div v-if="!filteredOptions.length" class="app-select-empty">没有匹配的选项</div></div></div></transition></div>
</template>
