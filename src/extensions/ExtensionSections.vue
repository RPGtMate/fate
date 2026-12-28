<script setup lang="ts">
import type { Character } from '@/types'
import { useExtensionPages } from '.'
import ExtensionSection from './ExtensionSection.vue'

/** The `sheet` places of all extensions, under the name on the open character's sheet. */
const character = defineModel<Character>({ required: true })
const sections = useExtensionPages('sheet')
</script>

<template>
	<extension-section
		v-for="section in sections"
		:key="section.path"
		v-model="character"
		:section="section"
	/>
</template>
