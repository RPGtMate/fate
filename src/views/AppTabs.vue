<script setup lang="ts">
import { computed } from 'vue'
import { IonTabBar, IonTabButton, IonTabs, IonLabel, IonBadge, IonIcon, IonPage, IonRouterOutlet } from '@ionic/vue'
import AdvantageIcon from '@/modules/sonder@core-skills/src/assets/icons/Advantage.svg'
import PositiveIcon from '@/assets/icons/PositiveDice.svg'
import { settings } from 'ionicons/icons'
import { ROUTES } from '@/router'
import { hasBadge, useExtensionPages } from '@/extensions'

const extensionPages = useExtensionPages('tab')
// One list on purpose: ion-tab-bar does not see the button of a v-for that has only one.
const tabs = computed(() => [
	{ tab: 'character', href: ROUTES.CHARACTER_SHEET, icon: AdvantageIcon, title: 'tabs.character.title' },
	{ tab: 'roll-dice', href: ROUTES.ROLL_DICE, icon: PositiveIcon, title: 'tabs.roll-dice.title' },
	...extensionPages.value.map(page => ({ tab: page.path, href: page.path, icon: page.icon, title: page.title })),
	{ tab: 'settings', href: ROUTES.SETTINGS, icon: settings, title: 'tabs.settings.title' }
])
</script>

<template>
	<ion-page>
		<ion-tabs>
			<ion-router-outlet></ion-router-outlet>
			<ion-tab-bar slot="bottom">
				<ion-tab-button
					v-for="button in tabs"
					:key="button.tab"
					:tab="button.tab"
					:href="button.href"
				>
					<ion-icon
						aria-hidden="true"
						:icon="button.icon"
					/>
					<ion-label>{{ $t(button.title) }}</ion-label>
					<ion-badge
						v-if="hasBadge(button.tab)"
						color="danger"
						aria-hidden="true"
					/>
				</ion-tab-button>
			</ion-tab-bar>
		</ion-tabs>
	</ion-page>
</template>
