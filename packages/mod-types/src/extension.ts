import type { Component, Ref } from 'vue'
import type { Character } from './character'
import type { FateContext } from './context'

/**
 * A place in the app that the extension fills.
 * `tab`: a button in the bottom bar, before Settings. `settings`: a line in the settings list. `sheet`: a section under the name on the open character's sheet.
 */
export interface FateExtensionPage {
	/** Lowercase letters, digits and hyphens; part of the page's address. */
	id: string
	place: 'tab' | 'settings' | 'sheet'
	/** An i18n key; `t.name` stands for `<modId>.name`, as in manifest.json. */
	title: string
	/** An icon from `ionicons/icons`, or an SVG data URL. */
	icon: string
	/**
	 * Never rendered before `setup` has finished.
	 * `tab` and `settings`: inside the host's `<ion-page>`, kept while other pages are open, with the prop `active: boolean` (is the page on the screen).
	 * `sheet`: with `v-model` for the character, like the component of a sheet mod.
	 */
	component: Component
}

/** The extension's own storage on this device. It is deleted together with the extension. Values must be structured-cloneable. */
export interface FateExtensionStore {
	get<T>(key: string): Promise<T | undefined>
	/** All entries are written, or none. An `undefined` value deletes the entry. */
	set(entries: Record<string, unknown>): Promise<void>
}

/** The characters of this device. What is handed out is a copy; changes go through `change`. */
export interface FateExtensionCharacters {
	/** The one open on the character tab. */
	openId: Readonly<Ref<number | undefined>>
	list(): Promise<Character[]>
	get(id: number): Promise<Character | undefined>
	add(character: Omit<Character, 'id'>): Promise<Character>
	remove(id: number): Promise<void>
	/** Changes the latest version in place, also when the character is open, and saves it. Resolves to undefined if it no longer exists. */
	change(id: number, edit: (character: Character) => void): Promise<Character | undefined>
	/** After every save, creation and removal (`undefined`), whoever caused it. Returns a function that stops listening. */
	onChange(handler: (id: number, character: Character | undefined) => void): () => void
}

/** What `setup` gets. */
export interface FateExtensionHost {
	store: FateExtensionStore
	characters: FateExtensionCharacters
	/** Gives something to the mods that have this one in their `dependencies`. Call it in `setup`. */
	provide(api: unknown): void
	/** What an extension from this mod's own `dependencies` has provided. Its `setup` has finished by now. */
	use<T>(modId: string): T
	/** The mods that can be on a character sheet and work on this device. `core`: what a new character gets by default. */
	sheetMods(): { id: string; version: string; name: string; core: boolean }[]
	/** What the sheet gets when it opens this character: a copy with everything its mods add at the start, and their context (`shared`, `constants`). Nothing is stored. */
	install(character: Character): Promise<{ character: Character; context: FateContext }>
	/** The whole character sheet for any character, also one that is not stored here: `<component :is="host.CharacterView" v-model="character" />`, with `without-avatar` to leave out the picture. The object must be reactive; the sheet edits it in place. */
	CharacterView: Component
	/** A dot on the button of one of this extension's tabs. */
	badge(page: string, on: boolean): void
	/** A native Capacitor plugin by its name, or undefined if this build of the app does not have it. */
	native<T>(plugin: string): T | undefined
}

/** The `extension` capability: a mod that adds to the app itself, not to one character. */
export interface FateExtension {
	pages?: FateExtensionPage[]
	/** Once per start of the app, after the screen is up. An error here turns off this extension, not the app. */
	setup?(host: FateExtensionHost): Promise<void> | void
}

const PLACES = ['tab', 'settings', 'sheet']

/** Used by validateBundleShape. Throws on the first problem. */
export function validateExtension(given: unknown): void {
	const extension = given as Record<string, unknown> | null
	if (!extension || typeof extension !== 'object') {
		throw new Error('bundle.extension must be an object')
	}
	if (extension.setup !== undefined && typeof extension.setup !== 'function') {
		throw new Error('bundle.extension.setup must be a function')
	}
	if (extension.pages === undefined) {
		return
	}
	if (!Array.isArray(extension.pages)) {
		throw new Error('bundle.extension.pages must be an array')
	}
	const ids = new Set<string>()
	extension.pages.forEach((given, index) => {
		const page = given as Record<string, unknown> | null
		if (
			!page ||
			typeof page.id !== 'string' ||
			!/^[a-z0-9-]+$/.test(page.id) ||
			!PLACES.includes(page.place as string) ||
			typeof page.title !== 'string' ||
			typeof page.icon !== 'string' ||
			!page.component
		) {
			throw new Error(`bundle.extension.pages[${index}] must be { id: "a-z0-9-", place: "tab" | "settings" | "sheet", title: string, icon: string, component }`)
		}
		if (ids.has(page.id)) {
			throw new Error(`bundle.extension.pages has two pages with the id "${page.id}"`)
		}
		ids.add(page.id)
	})
}
