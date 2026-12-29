import { alertController } from '@ionic/vue'
import i18n from '@/i18n'
import { modsService } from '@/db/tables/mods'
import { getIndex } from '@/mods/registryClient'
import { ModRegistry } from '@/mods/modRegistry'
import {
	changeRegistryVersion,
	checkForUpdates,
	installFromRegistry,
	setEnabled,
	updateFromRegistry,
	type InstallOutcome,
	type SimpleOutcome
} from '@/mods/installService'
import { dependentsOf, leftWithoutRequirements, manifestOf, missingRequirements } from './requirements'

/** Not needed, but nearly always wanted together. Asked for in the same way. */
export const GOES_WITH: Record<string, string[]> = { 'rpgtmate@accelerated': ['rpgtmate@approaches'] }

export async function offerCompanions(id: string): Promise<void> {
	const { index } = await getIndex()
	for (const other of GOES_WITH[id] ?? []) {
		const entry = index?.mods.find(mod => mod.id === other)
		if (!entry || (await modsService.get(other))) continue
		const { t, locale } = i18n.global
		const name = (entry.strings[locale.value] ?? entry.strings.en)?.name ?? other
		if (await confirm(`${t('settings.mods.detail.install')}: ${name}?`, t('settings.mods.detail.install'))) await installFromRegistry(other)
	}
}

async function nameOf(id: string): Promise<string> {
	const { t, locale } = i18n.global
	const entry = (await getIndex()).index?.mods.find(mod => mod.id === id)
	const name = ModRegistry.get(id)?.manifest.name
	return (entry?.strings[locale.value] ?? entry?.strings.en)?.name ?? (name ? t(name) : id)
}
const namesOf = async (ids: string[]) => (await Promise.all(ids.map(nameOf))).join(', ')
const labelled = async (what: 'off' | 'on' | 'get' | 'back', ids: string[]) => i18n.global.t(`settings.mods.needs.${what}`, { mods: await namesOf(ids) })

/** Runs `action` (install, update, turn on). If it failed only because other mods are missing or off, names them all and, after a yes, gets or turns them on first. */
export async function withRequirements(action: () => Promise<InstallOutcome>): Promise<InstallOutcome>
export async function withRequirements(action: () => Promise<SimpleOutcome>): Promise<SimpleOutcome>
export async function withRequirements(action: () => Promise<SimpleOutcome>): Promise<SimpleOutcome> {
	const result = await action()
	if (result.ok || !result.needs) return result
	const { index } = await getIndex()
	const rows = new Map((await modsService.getAll()).map(row => [row.id, row]))
	const on: string[] = []
	const get: string[] = []
	/** In the order in which they have to be done: what a mod needs comes before it. */
	const order: string[] = []
	const seen = new Set<string>()
	const add = (id: string): boolean => {
		if (seen.has(id)) return true
		seen.add(id)
		const row = rows.get(id)
		const isOff = row && !row.enabled
		const entry = index?.mods.find(mod => mod.id === id)
		if (!isOff && !entry) return false
		const below = missingRequirements(isOff ? manifestOf(row) : { dependencies: entry!.dependencies })?.needs ?? []
		if (!below.every(add)) return false
		;(isOff ? on : get).push(id)
		order.push(id)
		return true
	}
	if (!result.needs.every(add)) return result
	const { t } = i18n.global
	const message = [on.length ? await labelled('on', on) : '', get.length ? await labelled('get', get) : ''].filter(Boolean).join('\n\n')
	if (!(await confirm(message, t(get.length ? 'settings.mods.detail.install' : 'settings.mods.actions.enable'))))
		return { ok: false, error: result.error, cancelled: true }
	for (const id of order) {
		let done: SimpleOutcome = on.includes(id) ? await setEnabled(id, true) : rows.has(id) ? await changeRegistryVersion(id) : await installFromRegistry(id)
		// It was off, and the version is too old as well.
		if (!done.ok && on.includes(id) && done.needs) done = await changeRegistryVersion(id)
		if (!done.ok) return done
	}
	const again = await action()
	if (again.ok || !again.needs?.every(id => on.includes(id))) return again
	for (const id of again.needs) {
		const newer = await changeRegistryVersion(id)
		if (!newer.ok) return newer
	}
	return action()
}

export interface UpdateAllOutcome {
	updated: string[]
	failed: { id: string; name: string; error: string }[]
}

/** Updates everything the store has a newer version of; what others need goes first. One that fails does not stop the rest. */
export async function updateAll(onStep: (id: string) => void = () => {}): Promise<UpdateAllOutcome> {
	const { index } = await getIndex()
	const waiting = (await checkForUpdates()).map(one => one.id)
	const order: string[] = []
	const seen = new Set<string>()
	const add = (id: string) => {
		if (seen.has(id)) return
		seen.add(id)
		Object.keys(index?.mods.find(mod => mod.id === id)?.dependencies ?? {}).forEach(add)
		if (waiting.includes(id)) order.push(id)
	}
	waiting.forEach(add)
	const outcome: UpdateAllOutcome = { updated: [], failed: [] }
	for (const id of order) {
		// It may have come along with another one.
		if (!(await checkForUpdates()).some(one => one.id === id)) {
			outcome.updated.push(id)
			continue
		}
		onStep(id)
		const result = await withRequirements(() => updateFromRegistry(id))
		if (result.ok) outcome.updated.push(id)
		else if (!result.cancelled) outcome.failed.push({ id, name: await nameOf(id), error: result.error })
	}
	return outcome
}

/** What went off together with a mod, to offer it when the mod is turned on again. */
const offWithKey = (id: string) => `modsOffWith:${id}`

/** Turns a mod on, with everything it needs, and offers what was turned off together with it. */
export async function turnOn(id: string): Promise<SimpleOutcome> {
	const result = await withRequirements(() => setEnabled(id, true))
	if (result.ok) await offerBack(id)
	return result
}

/** For a mod that is on again or installed again. */
export async function offerBack(id: string): Promise<void> {
	const before = JSON.parse(localStorage.getItem(offWithKey(id)) ?? '[]') as string[]
	localStorage.removeItem(offWithKey(id))
	const rows = await modsService.getAll()
	const off = dependentsOf(id, rows)
		.filter(row => !row.enabled && before.includes(row.id))
		.reverse()
	if (
		!off.length ||
		!(await confirm(
			await labelled(
				'back',
				off.map(row => row.id)
			),
			i18n.global.t('settings.mods.actions.enable')
		))
	)
		return
	for (const row of off) await setEnabled(row.id, true)
}

const enabledDependents = async (id: string) =>
	dependentsOf(id, await modsService.getAll())
		.filter(row => row.enabled)
		.map(row => row.id)

/** A line for the question before a mod is removed. */
export async function dependentsNote(id: string): Promise<string | undefined> {
	const ids = await enabledDependents(id)
	return ids.length ? labelled('off', ids) : undefined
}

/** Turns off everything that needs this mod. */
export async function turnOffDependents(id: string): Promise<void> {
	const ids = await enabledDependents(id)
	for (const one of ids) await setEnabled(one, false)
	if (ids.length) localStorage.setItem(offWithKey(id), JSON.stringify(ids))
}

/** Turns a mod off; if others need it, asks first and turns them off too. */
export async function turnOff(id: string): Promise<SimpleOutcome> {
	const note = await dependentsNote(id)
	if (note && !(await confirm(note, i18n.global.t('settings.mods.actions.disable')))) return { ok: false, error: '', cancelled: true }
	await turnOffDependents(id)
	return setEnabled(id, false)
}

/** At the start of the app: turns off what was left on without a mod it needs, and remembers it for the day that mod is turned on. */
export async function settleRequirements(): Promise<void> {
	try {
		const rows = await modsService.getAll()
		const left = leftWithoutRequirements(rows)
		for (const row of left) await modsService.setEnabled(row.id, false)
		for (const row of rows.filter(one => !one.enabled)) {
			const ids = dependentsOf(row.id, rows)
				.filter(one => left.includes(one))
				.map(one => one.id)
			if (ids.length) localStorage.setItem(offWithKey(row.id), JSON.stringify(ids))
		}
	} catch (e) {
		console.error('[mods] could not check what the mods need', e)
	}
}

async function confirm(message: string, action: string): Promise<boolean> {
	const alert = await alertController.create({
		message,
		cssClass: 'remove-mod-alert',
		htmlAttributes: { 'data-testid': 'requirements-alert' },
		buttons: [
			{ text: i18n.global.t('common.actions.cancel'), role: 'cancel' },
			{ text: action, role: 'confirm' }
		]
	})
	await alert.present()
	return (await alert.onDidDismiss()).role === 'confirm'
}
