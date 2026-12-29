<script setup lang="ts">
import { computed, ref } from 'vue'
import { IonIcon, IonCheckbox, IonItem, IonList, IonLabel, IonNote, IonInput, IonBadge, IonButton, IonSelect, IonSelectOption, IonToggle } from '@ionic/vue'
import { informationOutline, settings } from 'ionicons/icons'
import type { Character, CharacterModules } from '@/types'
import { getSheetModules } from '@/mods/getSheetModules'
import ModalWindow from '@/components/ui/ModalWindow.vue'
import ModuleInfo from '@/components/CharacterCreate/ModuleInfo.vue'
import useFate from '@/store/useFate'
import { ROUTES } from '@/router'
import CharacterService from '@/service/character.service'
import { useModuleSelection } from '@/composables/useModuleSelection'
import type { FateModuleManifest } from '@/modules/utils/types'
import { storeToRefs } from 'pinia'
import { APPROACHES_MOD, LIBRARY_MOD, modsOf, RULE_MODS, RULES, rulesOf, type Rules } from '@/mods/rules/rulesets'

const {
	initialConfig,
	initialName = '',
	mode
} = defineProps<{
	initialConfig?: CharacterModules
	initialName?: string
	mode: 'create' | 'update'
}>()

const emit = defineEmits<{
	create: [Character]
	update: [CharacterModules]
}>()

const { context } = storeToRefs(useFate())
const { modulesForDisplay, toggleModule, choose, importConfiguration, getConfigs } = useModuleSelection(getSheetModules(), initialConfig)

const sheetModules = [...getSheetModules().values()].map(({ id, tags }) => ({ id, core: tags.includes('core') }))
const has = (id: string) => sheetModules.some(mod => mod.id === id)
/** The rules are nothing but a choice of mods, so what is ticked below decides what is shown here. */
const rules = computed(() => rulesOf(modulesForDisplay.value.filter(mod => mod.isSelected).map(mod => mod.id)))
const available = RULES.filter(one => one === 'core' || has(`rpgtmate@${one}`))
function setRules(next: Rules, approaches: boolean) {
	choose(
		RULE_MODS,
		modsOf(next, approaches, sheetModules).filter(id => RULE_MODS.includes(id) || id === LIBRARY_MOD)
	)
}

const name = ref<string>(initialName || '')

const selectedModule = ref<(typeof modulesForDisplay.value)[number] | undefined>(undefined)
const isModalOpen = ref(false)

function openModuleModal(mod: (typeof modulesForDisplay.value)[number]) {
	selectedModule.value = mod
	isModalOpen.value = true
}

function isConfigurable(mod: FateModuleManifest): boolean {
	return !!mod.config?.options?.length
}

async function importModules() {
	const input = document.createElement('input')
	input.type = 'file'
	input.accept = CharacterService.CHARACTER_MODULE_EXTENSION
	input.onchange = async (event: Event) => {
		const file = (event.target as HTMLInputElement).files?.[0]
		if (file) {
			const modules = await CharacterService.importCharacterModules(file)
			importConfiguration(modules)
		}
	}
	input.click()
}

async function create() {
	const character: Character = {
		...context.value.templates.character,
		name: name.value,
		_modules: getConfigs()
	}

	emit('create', character)
}

async function update() {
	emit('update', getConfigs())
}
</script>

<template>
	<ion-list inset>
		<ion-item>
			<ion-input
				v-model="name"
				data-testid="character-name-input"
				:disabled="!!initialName"
				:label="$t('character.name')"
			/>
		</ion-item>
		<ion-item v-if="available.length > 1">
			<ion-select
				data-testid="rules-select"
				interface="popover"
				:label="$t('common.rules')"
				:value="rules.rules"
				@ion-change="setRules($event.detail.value, $event.detail.value === 'accelerated' && has(APPROACHES_MOD))"
			>
				<ion-select-option
					v-for="one in available"
					:key="one"
					:value="one"
				>
					Fate {{ one[0]!.toUpperCase() + one.slice(1) }}
				</ion-select-option>
			</ion-select>
		</ion-item>
		<ion-item
			v-else
			:router-link="ROUTES.SETTINGS_MODS"
			detail
			data-testid="more-rules"
		>
			<ion-label class="ion-text-wrap">
				Fate Core
				<p>{{ $t('settings.mods.moreRules') }}</p>
			</ion-label>
		</ion-item>
		<ion-item v-if="has(APPROACHES_MOD)">
			<ion-toggle
				data-testid="approaches-toggle"
				:checked="rules.approaches"
				@ion-change="setRules(rules.rules, $event.detail.checked)"
			>
				{{ $t(`${APPROACHES_MOD}.label`) }}
			</ion-toggle>
		</ion-item>
	</ion-list>

	<ion-label>
		<h2 class="px-8">{{ $t('modules.selected') }}:</h2>
	</ion-label>
	<ion-list inset>
		<ion-item
			v-for="mod in modulesForDisplay"
			:key="mod.id"
			data-testid="module-list-item"
		>
			<ion-checkbox
				slot="start"
				:data-testname="mod.id"
				data-testid="module-checkbox"
				:checked="mod.isSelected"
				:disabled="mod.disabled"
				@ion-change="toggleModule(mod.id)"
			/>

			<ion-label>
				<h3>
					{{ $t(mod.name) }}
					<ion-note>{{ mod.version }}</ion-note>
				</h3>
				<p>{{ $t(mod.description.short) }}</p>
				<ion-note
					v-if="mod.disabled && mod.reason"
					class="text-danger text-xs"
				>
					{{ mod.reason }}
				</ion-note>
			</ion-label>

			<!-- Show how many keys are in the config, just for example -->
			<ion-badge v-if="Object.keys(mod.configuration).length">
				{{ Object.keys(mod.configuration).length }}
			</ion-badge>

			<!-- Button to open modal to edit config -->
			<ion-button
				slot="end"
				:data-testname="mod.id"
				data-testid="module-settings-button"
				:disabled="isConfigurable(mod) ? mod.disabled : false"
				fill="clear"
				:class="isConfigurable(mod) ? '' : 'text-primary'"
				@click.stop="openModuleModal(mod)"
			>
				<!-- If the module has config options we can show 'settings' icon -->
				<ion-icon :icon="isConfigurable(mod) ? settings : informationOutline" />
			</ion-button>
		</ion-item>
	</ion-list>

	<ion-note class="text-center block">
		{{ $t('common.or') }}
	</ion-note>
	<ion-button
		class="mx-4"
		expand="block"
		fill="clear"
		@click="importModules"
	>
		{{ $t('modules.import.title') }}
	</ion-button>
	<ion-button
		data-testid="create-character-form-button"
		class="mx-4 mb-8"
		:disabled="!name"
		expand="block"
		color="primary"
		@click="mode === 'update' ? update() : create()"
	>
		{{ $t(mode === 'update' ? 'common.actions.update' : 'common.actions.create') }}
	</ion-button>

	<ModalWindow
		v-if="selectedModule"
		v-model="isModalOpen"
		:title="$t(selectedModule?.name || '')"
	>
		<ModuleInfo
			v-model="selectedModule.configuration"
			:fate-module="selectedModule"
		/>
	</ModalWindow>
</template>
