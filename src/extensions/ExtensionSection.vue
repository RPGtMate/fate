<script setup lang="ts">
import { computed, onErrorCaptured, ref } from 'vue'
import type { Character } from '@/types'
import { findExtensionPage, type ExtensionPage } from '.'

/** One of them. An extension that fails here disappears; the sheet goes on. */
const character = defineModel<Character>({ required: true })
const { section } = defineProps<{ section: ExtensionPage }>()
const page = computed(() => findExtensionPage(section.mod, section.id))
const failed = ref(false)

onErrorCaptured(e => {
	failed.value = true
	console.error(`[extensions] the section "${section.id}" of "${section.mod}" failed`, e)
	return false
})
</script>

<template>
	<component
		:is="page.component"
		v-if="page?.state.status === 'ready' && !failed"
		v-model="character"
	/>
</template>
