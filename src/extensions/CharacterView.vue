<script setup lang="ts">
import { provide, ref, watch } from 'vue'
import type { Character, FateContext } from '@/types'
import type { FateModuleComponent } from '@/modules/utils/types'
import { constants, templates } from '@/utils/config'
import { installModules } from '@/modules/utils/installModules'
import { getModules } from '@/modules/utils/getModules'
import { mergeComponents } from '@/utils/helpers/mergeComponents'
import { clone } from '@/utils/helpers/clone'
import CharacterIdentity from '@/components/CharacterSheet/parts/CharacterIdentity.vue'

/**
 * The sheet of any character, for extensions. CharacterSheet shows the one that is open in the app; this one makes a context of its own,
 * so the two do not touch each other. Mods that the character has and this device does not are left out, their data stays.
 */
const character = defineModel<Character>({ required: true })
const { withoutAvatar } = defineProps<{ withoutAvatar?: boolean }>()

const empty = (): FateContext => clone({ modules: {}, constants, templates, shared: {}, components: [] })
const context = ref<FateContext>(empty())
provide('context', context)

const components = ref<FateModuleComponent[]>([])
const error = ref('')
let turn = 0

watch(
	[character, () => JSON.stringify(character.value._modules)],
	async () => {
		const mine = ++turn
		const next = empty()
		try {
			await installModules(next, character.value, getModules(character.value._modules))
			if (mine !== turn) return
			context.value = next
			components.value = mergeComponents(next.components)
			error.value = ''
		} catch (e) {
			if (mine !== turn) return
			components.value = []
			error.value = e instanceof Error ? e.message : String(e)
		}
	},
	{ immediate: true }
)
</script>

<template>
	<div class="flex flex-col p-2 gap-8">
		<CharacterIdentity
			v-model="character"
			:class="{ 'without-avatar': withoutAvatar }"
		/>
		<p v-if="error">{{ error }}</p>
		<component
			:is="component.component"
			v-for="component in components"
			:key="component.id"
			v-model="character"
		/>
	</div>
</template>

<style scoped>
/* The picture is the first of the two parts of CharacterIdentity. */
.without-avatar > :deep(:first-child) {
	display: none;
}
</style>
