<script setup lang="ts">
import { ref, watch } from 'vue'
import { IonButton, IonContent, IonHeader, IonTitle, IonToolbar } from '@ionic/vue'
import type { Character } from '@fate-app/mod-types'
import { characters, host, starts } from './state'

const { active } = defineProps<{ active: boolean }>()

/** A copy: what is changed on this sheet is not saved. */
const shown = ref<Character>()
const show = (character: Character) => (shown.value = structuredClone(character))

watch(
	() => active,
	on => on && host.badge('main', false),
	{ immediate: true }
)
</script>

<template>
	<ion-header>
		<ion-toolbar>
			<ion-title>{{ $t('sonder@example-extension.name') }}</ion-title>
		</ion-toolbar>
	</ion-header>
	<ion-content>
		<p data-testid="example-extension-count">{{ $t('sonder@example-extension.count', { count: starts }) }}</p>
		<p data-testid="example-extension-characters">{{ $t('sonder@example-extension.characters', { count: characters.length }) }}</p>
		<div
			v-for="character in characters"
			:key="character.id"
		>
			<ion-button
				data-testid="example-extension-show"
				@click="show(character)"
				>{{ character.name }}</ion-button
			>
			<ion-button
				fill="clear"
				data-testid="example-extension-rename"
				@click="host.characters.change(character.id, one => (one.name += '!'))"
				>{{ $t('sonder@example-extension.rename') }}</ion-button
			>
		</div>
		<component
			:is="host.CharacterView"
			v-if="shown"
			:key="shown.id"
			v-model="shown"
			data-testid="example-extension-sheet"
		/>
	</ion-content>
</template>
