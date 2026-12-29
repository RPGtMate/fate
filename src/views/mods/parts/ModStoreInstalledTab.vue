<script setup lang="ts">
import { IonBadge, IonButton, IonButtons, IonItem, IonLabel, IonList, IonNote, IonSpinner } from '@ionic/vue'
import { computed, onMounted, ref } from 'vue'
import { ModRegistry, type ModSource, type ModStatus } from '@/mods/modRegistry'
import { safeManifest } from '@/mods/loader'
import { askToReloadAfter } from '@/mods/reloadState'
import { registerModTranslations } from '@/mods/registerModTranslations'
import { modsService } from '@/db/tables/mods'
import { checkForUpdates, getCharactersUsingMod, update, updateFromRegistry, remove } from '@/mods/installService'
import { dependentsNote, turnOff, turnOffDependents, turnOn, updateAll, withRequirements } from '@/extensions/withRequirements'
import { confirmRemoveMod } from '@/utils/helpers/dialog'
import { showErrorToast, showSuccessToast, showWarningToast } from '@/utils/helpers/toast'
import useCharacter from '@/store/useCharacter'
import i18n from '@/i18n'

const { t } = i18n.global
const characterStore = useCharacter()

interface ModRow {
	id: string
	name: string
	version: string
	source: ModSource
	status: ModStatus
	error?: string
	blocked?: boolean
	updateAvailable: boolean
}

const rows = ref<ModRow[]>([])
const busyId = ref<string | null>(null)
const updatingId = ref<string | null>(null)
const isUpdatingAll = ref(false)
/** Mods from an address of their own cannot tell whether there is something new, so they are left to their own button. */
const updateCount = computed(() => rows.value.filter(row => row.updateAvailable && row.source === 'registry').length)

async function refresh() {
	try {
		const [storedRows, availableUpdates] = await Promise.all([modsService.getAll(), checkForUpdates()])
		const updateIds = new Set(availableUpdates.map(update => update.id))
		rows.value = storedRows.map(stored => {
			const record = ModRegistry.get(stored.id)
			if (record) {
				return {
					id: stored.id,
					name: record.manifest.name || stored.id,
					version: record.manifest.version,
					source: record.source,
					status: record.status,
					error: record.error,
					blocked: stored.blocked,
					updateAvailable: stored.source === 'url' || updateIds.has(stored.id)
				}
			}
			// Not loaded this session (e.g. disabled before this boot) — fall back to the stored manifest for display.
			const fallback = safeManifest(stored)
			try {
				registerModTranslations(stored.id, JSON.parse(stored.translationsJson || '{}'))
			} catch {
				// Malformed stored translations — name display falls back to the raw id.
			}
			return {
				id: stored.id,
				name: fallback.name || stored.id,
				version: fallback.version || stored.version,
				source: stored.source,
				status: 'disabled' as ModStatus,
				blocked: stored.blocked,
				updateAvailable: stored.source === 'url' || updateIds.has(stored.id)
			}
		})
	} catch (e) {
		await showErrorToast('settings.mods.errors.list', { error: e instanceof Error ? e.message : String(e) })
	}
}

onMounted(refresh)
defineExpose({ refresh })

async function toggleEnabled(row: ModRow) {
	busyId.value = row.id
	try {
		const result = await askToReloadAfter(() => (row.status === 'disabled' ? turnOn(row.id) : turnOff(row.id)))
		if (!result.ok && !result.cancelled) {
			await showErrorToast('settings.mods.errors.action', { error: result.error })
		}
	} finally {
		busyId.value = null
		await refresh()
	}
}

async function retry(row: ModRow) {
	busyId.value = row.id
	try {
		const result = await askToReloadAfter(() => turnOn(row.id))
		if (!result.ok && !result.cancelled) {
			await showErrorToast('settings.mods.errors.action', { error: result.error })
		}
	} finally {
		busyId.value = null
		await refresh()
	}
}

async function updateMod(row: ModRow) {
	busyId.value = row.id
	updatingId.value = row.id
	try {
		const result = await askToReloadAfter(() => withRequirements(() => (row.source === 'registry' ? updateFromRegistry(row.id) : update(row.id))))
		if (result.ok) {
			await showSuccessToast('settings.mods.updateSuccess', { id: t(row.name) })
		} else if (!result.cancelled) {
			await showErrorToast('settings.mods.errors.action', { error: result.error })
		}
	} finally {
		busyId.value = null
		updatingId.value = null
		await refresh()
	}
}

async function updateEverything() {
	isUpdatingAll.value = true
	try {
		const { updated, failed } = await askToReloadAfter(() => updateAll(id => (updatingId.value = id)))
		if (failed.length) {
			await showErrorToast('settings.mods.errors.action', { error: failed.map(one => `${one.name}: ${one.error}`).join('; ') })
		} else if (updated.length) {
			await showSuccessToast('settings.mods.updateAllSuccess', { count: updated.length })
		}
	} catch (e) {
		await showErrorToast('settings.mods.errors.action', { error: e instanceof Error ? e.message : String(e) })
	} finally {
		isUpdatingAll.value = false
		updatingId.value = null
		await refresh()
	}
}

async function removeMod(row: ModRow) {
	const usedBy = await getCharactersUsingMod(row.id)
	if (
		!(await confirmRemoveMod(
			t(row.name),
			usedBy.map(character => character.name),
			await dependentsNote(row.id)
		))
	) {
		return
	}

	busyId.value = row.id
	try {
		const result = await askToReloadAfter(async () => {
			await turnOffDependents(row.id)
			return remove(row.id)
		})
		if (!result.ok) {
			await showErrorToast('settings.mods.errors.action', { error: result.error })
			return
		}
		if (result.uninstallFailures) {
			await showWarningToast('settings.mods.errors.uninstallPartial', { characters: result.uninstallFailures.join(', ') })
		}
		const currentId = characterStore.character?.id
		if (currentId != null && usedBy.some(character => character.id === currentId)) {
			await characterStore.loadCharacter(currentId)
		}
	} finally {
		busyId.value = null
		await refresh()
	}
}
</script>

<template>
	<div
		v-if="updateCount || isUpdatingAll"
		class="px-4 pt-4"
	>
		<ion-button
			expand="block"
			data-testid="installed-mods-update-all"
			:disabled="isUpdatingAll || !!busyId"
			@click="updateEverything"
		>
			<ion-spinner
				v-if="isUpdatingAll"
				name="crescent"
				class="me-2 size-4"
				aria-hidden="true"
			/>
			{{ isUpdatingAll ? $t('settings.mods.detail.updating') : $t('settings.mods.actions.updateAll', { count: updateCount }) }}
		</ion-button>
	</div>
	<ion-list
		v-if="rows.length"
		:inset="true"
	>
		<ion-item
			v-for="row in rows"
			:key="row.id"
			lines="full"
			data-testid="installed-mod-row"
			:data-testname="row.id"
		>
			<ion-label>
				<h2>{{ $t(row.name) }}</h2>
				<p>{{ row.id }} · v{{ row.version }} · {{ $t(`settings.mods.source.${row.source}`) }}</p>
				<p v-if="row.error">{{ row.error }}</p>
				<p v-if="row.blocked">{{ $t('settings.mods.blocked', { id: row.id }) }}</p>
				<ion-badge :color="row.status === 'loaded' ? 'success' : row.status === 'errored' ? 'danger' : 'medium'">
					{{ $t(`settings.mods.status.${row.status}`) }}
				</ion-badge>
				<ion-buttons class="mt-2 -ms-2 flex-wrap">
					<ion-button
						v-if="row.status === 'errored'"
						data-testid="installed-mod-retry"
						:disabled="busyId === row.id || isUpdatingAll"
						@click="retry(row)"
					>
						{{ $t('settings.mods.actions.retry') }}
					</ion-button>
					<ion-button
						v-else
						data-testid="installed-mod-enable-toggle"
						:disabled="busyId === row.id || isUpdatingAll"
						@click="toggleEnabled(row)"
					>
						{{ $t(row.status === 'disabled' ? 'settings.mods.actions.enable' : 'settings.mods.actions.disable') }}
					</ion-button>
					<ion-button
						v-if="row.updateAvailable"
						data-testid="installed-mod-update"
						:disabled="busyId === row.id || isUpdatingAll"
						@click="updateMod(row)"
					>
						<ion-spinner
							v-if="updatingId === row.id"
							name="crescent"
							class="me-1 size-4"
							aria-hidden="true"
						/>
						{{ $t(updatingId === row.id ? 'settings.mods.detail.updating' : 'settings.mods.actions.update') }}
					</ion-button>
					<ion-button
						color="danger"
						data-testid="installed-mod-remove"
						:disabled="busyId === row.id || isUpdatingAll"
						@click="removeMod(row)"
					>
						{{ $t('settings.mods.actions.remove') }}
					</ion-button>
				</ion-buttons>
			</ion-label>
		</ion-item>
	</ion-list>
	<ion-note
		v-else
		class="ion-padding block"
	>
		{{ $t('settings.mods.empty') }}
	</ion-note>
</template>
