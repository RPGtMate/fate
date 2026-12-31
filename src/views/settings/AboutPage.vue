<script setup lang="ts">
import { IonPage, IonItem, IonNote, IonLabel, IonIcon, IonList, IonContent, IonHeader, IonToolbar, IonBackButton, IonButtons, IonTitle, IonToggle } from '@ionic/vue'
import { version, author } from '@/../package.json'
import { openOutline } from 'ionicons/icons'
import { isIos } from '@/utils/helpers/platform'
import { ROUTES } from '@/router'
import { onMounted, ref } from 'vue'
import { Capacitor } from '@capacitor/core'
import { App as CapApp } from '@capacitor/app'
import useAppUpdate from '@/composables/useAppUpdate'
import { canUpdate, setWantsUpdates, wantsUpdates } from '@/utils/helpers/appUpdate'

const ABOUT_APP = {
	version,
	author: author.name,
	modAuthor: 'RPGtMate',
	github: {
		title: 'GitHub',
		url: 'https://github.com/RPGtMate/fate'
	},
	license: {
		title: 'MIT License',
		url: 'https://opensource.org/license/mit'
	},
	privacyPolicy: {
		url: ROUTES.SETTINGS_PRIVACY_POLICY
	},
	legal: {
		url: ROUTES.SETTINGS_LEGAL
	}
}
const { lookForUpdate } = useAppUpdate()
const autoUpdate = ref(wantsUpdates())
function toggleAutoUpdate(on: boolean) {
	autoUpdate.value = on
	setWantsUpdates(on)
}
/** On a phone the version of the installed file, such as 2.0.1-table.15. */
const installed = ref<string>(version)
onMounted(async () => {
	if (Capacitor.isNativePlatform()) installed.value = (await CapApp.getInfo()).version
})
</script>

<template>
	<ion-page>
		<ion-header>
			<ion-toolbar>
				<ion-buttons slot="start">
					<ion-back-button
						:default-href="ROUTES.SETTINGS"
						:text="isIos ? $t('common.actions.back') : undefined"
					/>
				</ion-buttons>
				<ion-title class="px-4">
					{{ $t('settings.about-app.title') }}
				</ion-title>
			</ion-toolbar>
		</ion-header>
		<ion-content>
			<ion-list :inset="true">
				<ion-item :detail="false">
					<ion-label>{{ $t('settings.about-app.version') }}</ion-label>
					<ion-note
						slot="end"
						class="text-sm self-center"
						>{{ installed }}</ion-note
					>
				</ion-item>
				<ion-item>
					<ion-label>{{ $t('settings.about-app.author') }}</ion-label>
					<ion-note
						slot="end"
						class="text-sm self-center"
					>
						{{ ABOUT_APP.author }}
					</ion-note>
				</ion-item>
				<ion-item :detail="false">
					<ion-label>{{ $t('settings.about-app.mod-author') }}</ion-label>
					<ion-note
						slot="end"
						class="text-sm self-center"
						>{{ ABOUT_APP.modAuthor }}</ion-note
					>
				</ion-item>
				<ion-item
					:router-link="ABOUT_APP.privacyPolicy.url"
					detail
				>
					<ion-label>{{ $t('settings.about-app.privacy-policy.title') }}</ion-label>
				</ion-item>
				<ion-item
					:router-link="ABOUT_APP.legal.url"
					detail
				>
					<ion-label>{{ $t('settings.about-app.legal.title') }}</ion-label>
				</ion-item>
				<ion-item
					:href="ABOUT_APP.github.url"
					:detail="false"
				>
					<ion-label>{{ $t('settings.about-app.source-code') }}</ion-label>
					<ion-note
						slot="end"
						class="text-sm self-center flex gap-1 items-center"
					>
						{{ ABOUT_APP.github.title }}
						<ion-icon
							class="text-lg"
							:icon="openOutline"
						/>
					</ion-note>
				</ion-item>
				<ion-item
					:href="ABOUT_APP.license.url"
					:detail="false"
				>
					<ion-label>{{ $t('settings.about-app.license') }}</ion-label>
					<ion-note
						slot="end"
						class="text-sm self-center flex gap-1 items-center"
					>
						{{ ABOUT_APP.license.title }}
						<ion-icon
							class="text-lg"
							:icon="openOutline"
						/>
					</ion-note>
				</ion-item>
			</ion-list>
			<ion-list
				v-if="canUpdate()"
				:inset="true"
				data-testid="app-updates"
			>
				<ion-item>
					<ion-toggle
						:checked="autoUpdate"
						@ion-change="toggleAutoUpdate($event.detail.checked)"
						>{{ $t('settings.about-app.update.auto') }}</ion-toggle
					>
				</ion-item>
				<ion-item
					button
					:detail="false"
					@click="lookForUpdate(true)"
				>
					<ion-label color="primary">{{ $t('settings.about-app.update.check') }}</ion-label>
				</ion-item>
			</ion-list>
		</ion-content>
	</ion-page>
</template>
