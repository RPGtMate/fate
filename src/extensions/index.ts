import { computed, reactive, type Component } from 'vue'
import semver from 'semver'
import { Capacitor, registerPlugin } from '@capacitor/core'
import type { Character, FateContext } from '@/types'
import type { FateExtensionHost, FateExtensionPage } from '@fate-app/mod-types'
import { version } from '../../package.json'
import { ModRegistry } from '@/mods/modRegistry'
import { getSheetModules } from '@/mods/getSheetModules'
import { clone } from '@/utils/helpers/clone'
import { constants, templates } from '@/utils/config'
import { extensionCharacters } from './characters'
import { extensionStore } from './store'

/** Extensions: mods that add to the app itself. README.md in this folder explains the parts and lists every place in the app that knows about them. */

/** The state of each extension's `setup`. Its pages are shown once it is `ready`. */
export type ExtensionState = { status: 'starting' | 'ready' | 'failed'; error?: string }
export type ExtensionPage = Omit<FateExtensionPage, 'component'> & { mod: string; path: string }

const states = reactive<Record<string, ExtensionState>>({})
const badges = reactive<Record<string, boolean>>({})

const pathOf = (mod: string, page: Pick<FateExtensionPage, 'id' | 'place'>) =>
	`/tabs/${page.place === 'settings' ? 'settings/' : ''}extension/${mod}/${page.id}`
/** Only of the extensions that `registerExtensions` has seen: one that was installed later needs the restart that the app asks for. */
const pagesOf = (mod: string): FateExtensionPage[] => (states[mod] ? (ModRegistry.get(mod)?.manifest.extension?.pages ?? []) : [])

export const useExtensionPages = (place: FateExtensionPage['place']) =>
	computed<ExtensionPage[]>(() =>
		Object.keys(states).flatMap(mod =>
			pagesOf(mod)
				.filter(page => page.place === place)
				.map(({ id, title, icon }) => {
					const path = pathOf(mod, { id, place })
					return { mod, id, place, icon, path, title: title.startsWith('t.') ? `${mod}${title.slice(1)}` : title }
				})
		)
	)

/** Not part of `ExtensionPage`: a tab bar that is drawn again forgets which page each tab was at. */
export const hasBadge = (path: string): boolean => !!badges[path]

export function findExtensionPage(mod: string, id: string): { component: Component; state: ExtensionState } | undefined {
	const page = pagesOf(mod).find(one => one.id === id)
	return page && { component: page.component, state: states[mod]! }
}

/** Makes the pages of all loaded extensions known, those with a higher `loadPriority` first. Call before the app is mounted, so the tab bar is complete from the start. */
export function registerExtensions(): void {
	const extensions = [...ModRegistry.getLoadedManifests().values()].filter(manifest => manifest.extension).sort((a, b) => b.loadPriority - a.loadPriority)
	for (const { id } of extensions) states[id] = { status: 'starting' }
}

/** Runs their `setup`, each after the mods it depends on. Call once, after the app is mounted. Never throws. */
export async function startExtensions(): Promise<void> {
	const all = Object.keys(states)
	if (!all.length) return

	const { default: CharacterView } = await import('./CharacterView.vue')
	const provided = new Map<string, unknown>()
	const running = new Map<string, Promise<void>>()

	/** `above`: who is waiting for it, to notice a circle. */
	const start = (id: string, above: string[] = []): Promise<void> => {
		const known = running.get(id)
		if (known) return known
		const run = (async () => {
			const record = ModRegistry.get(id)!
			try {
				const needs = Object.entries(record.manifest.dependencies ?? {})
				for (const [other, range] of needs) {
					const found = ModRegistry.get(other)
					if (found?.status !== 'loaded') throw new Error(`needs "${other}"`)
					if (!semver.satisfies(found.manifest.version, range)) throw new Error(`needs "${other}" ${range}, this is ${found.manifest.version}`)
					if (other === id || above.includes(other)) throw new Error(`"${id}" and "${other}" need each other`)
					if (!states[other]) continue // a sheet, dice or theme mod: nothing to start
					await start(other, [...above, id])
					if (states[other]?.status === 'failed') throw new Error(`"${other}" did not start`)
				}
				await record.manifest.extension!.setup?.(
					Object.freeze<FateExtensionHost>({
						store: extensionStore(id),
						characters: extensionCharacters(),
						provide: api => void provided.set(id, api),
						use: <T>(other: string) => {
							if (!needs.some(([one]) => one === other)) throw new Error(`"${other}" is not in the dependencies of "${id}"`)
							return provided.get(other) as T
						},
						sheetMods,
						install,
						CharacterView,
						badge(page, on) {
							badges[pathOf(id, { id: page, place: 'tab' })] = on
						},
						native: <T>(plugin: string) => (Capacitor.isPluginAvailable(plugin) ? (registerPlugin(plugin) as T) : undefined)
					})
				)
				states[id] = { status: 'ready' }
			} catch (e) {
				const error = e instanceof Error ? e.message : String(e)
				console.error(`[extensions] the setup of "${id}" failed`, e)
				states[id] = { status: 'failed', error }
				// Seen in the list of installed mods. A mod that is also on character sheets stays, only its pages are off.
				if (!record.manifest.components) ModRegistry.register({ ...record, status: 'errored', error })
			}
		})()
		running.set(id, run)
		return run
	}
	await Promise.all(all.map(id => start(id)))
}

const sheetMods: FateExtensionHost['sheetMods'] = () =>
	[...getSheetModules().values()].map(({ id, version, name, tags }) => ({ id, version, name, core: tags.includes('core') }))

const install: FateExtensionHost['install'] = async given => {
	const [{ installModules }, { getModules }] = await Promise.all([import('@/modules/utils/installModules'), import('@/modules/utils/getModules')])
	const character: Character = { _version: version, ...clone(given) }
	const context: FateContext = clone({ modules: {}, constants, templates, shared: {}, components: [] })
	await installModules(context, character, getModules(character._modules))
	return { character, context }
}
