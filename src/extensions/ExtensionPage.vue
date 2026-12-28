<script setup lang="ts">
import { computed, onErrorCaptured, ref } from 'vue'
import { useRoute } from 'vue-router'
import { IonBackButton, IonButtons, IonContent, IonHeader, IonPage, IonSpinner, IonTitle, IonToolbar, onIonViewDidEnter, onIonViewWillLeave } from '@ionic/vue'
import { findExtensionPage } from '.'
import { ROUTES } from '@/router'

/** A page of an extension. The outlet keeps every page alive, so each one stays with the address it was opened at. */
const { mod, page: id } = useRoute().params as { mod: string; page: string }
const page = computed(() => findExtensionPage(mod, id))
const crash = ref('')
/** Ionic tells only the page itself, not what is inside it. */
const active = ref(false)
onIonViewDidEnter(() => (active.value = true))
onIonViewWillLeave(() => (active.value = false))
const error = computed(() => crash.value || (page.value?.state.status === 'failed' ? page.value.state.error : ''))

onErrorCaptured(e => {
	crash.value = e instanceof Error ? e.message : String(e)
	console.error(`[extensions] the page "${id}" of "${mod}" failed`, e)
	return false
})
</script>

<template>
	<ion-page>
		<component
			:is="page.component"
			v-if="page?.state.status === 'ready' && !crash"
			:active="active"
		/>
		<template v-else>
			<ion-header>
				<ion-toolbar>
					<ion-buttons slot="start">
						<ion-back-button :default-href="ROUTES.SETTINGS_MODS" />
					</ion-buttons>
					<ion-title>{{ mod }}</ion-title>
				</ion-toolbar>
			</ion-header>
			<ion-content>
				<div class="grid content-center justify-center w-full h-full p-8 text-center gap-4">
					<template v-if="error">
						<h2 data-testid="mod-page-error">{{ $t('errors.boundary.title') }}</h2>
						<p>{{ error }}</p>
					</template>
					<ion-spinner
						v-else
						class="size-30"
					/>
				</div>
			</ion-content>
		</template>
	</ion-page>
</template>
