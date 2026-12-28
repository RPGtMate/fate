<script setup lang="ts">
import { IonBackButton, IonButtons, IonContent, IonHeader, IonTitle, IonToolbar } from '@ionic/vue'
import { starts } from './state'

defineProps<{ active: boolean }>()
</script>

<template>
	<ion-header>
		<ion-toolbar>
			<ion-buttons slot="start"><ion-back-button default-href="/tabs/settings" /></ion-buttons>
			<ion-title>{{ $t('sonder@example-extension.settings') }}</ion-title>
		</ion-toolbar>
	</ion-header>
	<ion-content>
		<p>{{ $t('sonder@example-extension.count', { count: starts }) }}</p>
	</ion-content>
</template>
