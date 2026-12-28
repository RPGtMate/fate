<script setup lang="ts">
import { SheetSection, type Character } from '@fate-app/mod-types'
import { starts } from './state'

const character = defineModel<Character>({ required: true })
</script>

<template>
	<SheetSection :title="$t('sonder@example-extension.name')">
		<p data-testid="example-extension-section">{{ character.name }}: {{ $t('sonder@example-extension.count', { count: starts }) }}</p>
	</SheetSection>
</template>
