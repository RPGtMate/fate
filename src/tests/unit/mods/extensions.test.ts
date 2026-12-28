import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import type { Character } from '@/types'
import type { FateExtension, FateExtensionHost } from '@fate-app/mod-types'

vi.mock('@/extensions/CharacterView.vue', () => ({ default: { name: 'CharacterView' } }))
vi.mock('@/store/useFate', () => ({
	default: () => ({ installCharacterModules: async (character: Character) => character, changeCharacterModules: vi.fn() })
}))
vi.mock('@/utils/helpers/toast', () => ({ showErrorToast: vi.fn(), showSuccessToast: vi.fn() }))
vi.mock('@/utils/helpers/dialog', () => ({ showError: vi.fn() }))

import db from '@/db/database'
import { deleteExtensionStore } from '@/extensions/store'
import useCharacter from '@/store/useCharacter'
import type * as Extensions from '@/extensions'

const Page = { render: () => null }
const page = (id: string, place: 'tab' | 'settings' | 'sheet') => ({ id, place, title: 't.title', icon: 'x', component: Page })

/** A fresh copy of the module each time: its state lives as long as the app does. */
async function start(mods: Record<string, FateExtension>, dependencies: Record<string, Record<string, string>> = {}): Promise<typeof Extensions> {
	vi.resetModules()
	const { ModRegistry } = await import('@/mods/modRegistry')
	for (const [id, extension] of Object.entries(mods)) {
		ModRegistry.register({
			manifest: { id, version: '1.0.0', name: id, tags: [], loadPriority: 1, extension, dependencies: dependencies[id] } as never,
			source: 'url',
			status: 'loaded'
		})
	}
	const extensions = await import('@/extensions')
	extensions.registerExtensions()
	await extensions.startExtensions()
	return extensions
}
async function hostOf(id = 'author@one'): Promise<FateExtensionHost> {
	let host!: FateExtensionHost
	await start({ [id]: { setup: given => void (host = given) } })
	// In the app the store has opened the last character by then.
	await useCharacter().loadCharacter(0)
	return host
}
const someone = (name: string) => ({ name, avatar: '', _modules: {} })

beforeEach(async () => {
	setActivePinia(createPinia())
	localStorage.clear()
	await Promise.all([db.characters.clear(), db.kv.clear()])
})

describe('extensions', () => {
	it('puts pages where they belong, with addresses and titles of their own', async () => {
		const { useExtensionPages, findExtensionPage } = await start({ 'author@one': { pages: [page('table', 'tab'), page('options', 'settings')] } })

		expect(useExtensionPages('tab').value).toEqual([
			{ mod: 'author@one', id: 'table', place: 'tab', icon: 'x', path: '/tabs/extension/author@one/table', title: 'author@one.title' }
		])
		expect(useExtensionPages('settings').value.map(one => one.path)).toEqual(['/tabs/settings/extension/author@one/options'])
		expect(findExtensionPage('author@one', 'table')?.state.status).toBe('ready')
		expect(findExtensionPage('author@one', 'other')).toBeUndefined()
	})

	it('a mod that fails does not stop the others', async () => {
		vi.spyOn(console, 'error').mockImplementation(() => {})
		const { findExtensionPage } = await start({
			'author@bad': {
				pages: [page('a', 'tab')],
				setup() {
					throw new Error('oh no')
				}
			},
			'author@good': { pages: [page('b', 'tab')] }
		})

		expect(findExtensionPage('author@bad', 'a')?.state).toEqual({ status: 'failed', error: 'oh no' })
		expect(findExtensionPage('author@good', 'b')?.state.status).toBe('ready')
	})

	it('shows a dot only for the page it was set for', async () => {
		let host!: FateExtensionHost
		const { hasBadge } = await start({ 'author@one': { pages: [page('a', 'tab'), page('b', 'tab')], setup: given => void (host = given) } })
		host.badge('a', true)
		expect([hasBadge('/tabs/extension/author@one/a'), hasBadge('/tabs/extension/author@one/b')]).toEqual([true, false])
		host.badge('a', false)
		expect(hasBadge('/tabs/extension/author@one/a')).toBe(false)
	})
})

describe('extensions that need each other', () => {
	const failure = (mods: typeof Extensions, id: string) => mods.findExtensionPage(id, 'p')?.state
	const pages = [page('p', 'tab')]

	it('starts the needed mod first and hands over what it provides', async () => {
		let got: unknown
		const mods = await start(
			{
				'author@names': { pages, setup: host => void (got = host.use<{ ask(): string }>('author@ai').ask()) },
				'author@ai': {
					setup: async host => {
						await new Promise(done => setTimeout(done, 5))
						host.provide({ ask: () => 'yes' })
					}
				}
			},
			{ 'author@names': { 'author@ai': '^1.0.0' } }
		)
		expect(got).toBe('yes')
		expect(failure(mods, 'author@names')?.status).toBe('ready')
	})

	it('does not start without it, with a wrong version, after its failure, in a circle, or behind its back', async () => {
		vi.spyOn(console, 'error').mockImplementation(() => {})
		const setup = vi.fn()
		const mods = await start(
			{
				'author@alone': { pages, setup },
				'author@newer': { pages, setup },
				'author@after': { pages, setup },
				'author@bad': {
					pages,
					setup() {
						throw new Error('oh no')
					}
				},
				'author@x': { pages, setup },
				'author@y': { pages, setup },
				'author@sly': { pages, setup: host => void host.use('author@bad') }
			},
			{
				'author@alone': { 'author@missing': '*' },
				'author@newer': { 'author@bad': '^2.0.0' },
				'author@after': { 'author@bad': '^1.0.0' },
				'author@x': { 'author@y': '*' },
				'author@y': { 'author@x': '*' }
			}
		)
		expect(setup).not.toHaveBeenCalled()
		for (const id of ['alone', 'newer', 'after', 'x', 'y', 'sly']) expect([id, failure(mods, `author@${id}`)?.status]).toEqual([id, 'failed'])
		expect(failure(mods, 'author@alone')?.error).toContain('author@missing')
	})
})

describe('what an extension needs', () => {
	it('is asked for before it is installed, other mods as before', async () => {
		vi.resetModules()
		const { ModRegistry } = await import('@/mods/modRegistry')
		const { missingRequirements } = await import('@/extensions/requirements')
		ModRegistry.register({ manifest: { id: 'author@ai', version: '1.0.0', tags: [] } as never, source: 'url', status: 'loaded' })
		ModRegistry.register({ manifest: { id: 'author@off', version: '1.0.0', tags: [] } as never, source: 'url', status: 'disabled' })
		const needs = (dependencies: Record<string, string>, capabilities = ['extension']) => missingRequirements({ capabilities, dependencies })?.needs
		expect(needs({ 'author@ai': '^1.0.0' })).toBeUndefined()
		expect(needs({ 'author@ai': '^2.0.0', 'author@off': '*', 'author@none': '*' })).toEqual(['author@ai', 'author@off', 'author@none'])
		expect(needs({ 'author@none': '*' }, ['sheetComponents'])).toEqual(['author@none'])
	})

	it('can also be an ordinary mod, and a failure is shown in the list of mods', async () => {
		vi.spyOn(console, 'error').mockImplementation(() => {})
		const setup = vi.fn()
		const extensions = await start(
			{ 'author@one': { pages: [page('p', 'sheet')], setup }, 'author@two': { setup } },
			{ 'author@one': { 'author@list': '^1.0.0' } }
		)
		expect(extensions.findExtensionPage('author@one', 'p')?.state.status).toBe('failed')
		expect(setup).toHaveBeenCalledTimes(1)
		const { ModRegistry: used } = await import('@/mods/modRegistry')
		expect([used.get('author@one')?.status, used.get('author@two')?.status]).toEqual(['errored', 'loaded'])
	})
})

describe('the store of an extension', () => {
	it('keeps each mod to itself and is written all or nothing', async () => {
		const one = await hostOf('author@one')
		const two = await hostOf('author@on')
		await one.store.set({ a: { x: 1 }, b: 2 })
		expect(await one.store.get('a')).toEqual({ x: 1 })
		expect(await two.store.get('a')).toBeUndefined()

		await one.store.set({ a: undefined, b: 3 })
		expect([await one.store.get('a'), await one.store.get('b')]).toEqual([undefined, 3])

		await expect(one.store.set({ b: 4, bad: () => {} })).rejects.toThrow()
		expect(await one.store.get('b')).toBe(3)

		await two.store.set({ b: 'two' })
		await deleteExtensionStore('author@on')
		expect([await one.store.get('b'), await two.store.get('b')]).toEqual([3, undefined])
	})
})

describe('the characters for an extension', () => {
	it('adds, changes and removes, and tells about each', async () => {
		const { characters } = await hostOf()
		const seen: [number, string | undefined][] = []
		const stop = characters.onChange((id, character) => seen.push([id, character?.name]))

		const { id } = await characters.add(someone('Ann'))
		const changed = await characters.change(id, one => void (one.name = 'Bea'))
		expect(changed?.name).toBe('Bea')
		expect((await characters.get(id))?.name).toBe('Bea')
		await characters.remove(id)
		expect(await characters.change(id, one => void (one.name = 'Cid'))).toBeUndefined()
		expect(seen).toEqual([
			[id, 'Ann'],
			[id, 'Bea'],
			[id, undefined]
		])
		stop()
		await characters.add(someone('Dan'))
		expect(seen).toHaveLength(3)
	})

	it('changes the open character where it is, with what was typed and not saved yet', async () => {
		const { characters } = await hostOf()
		const { id } = await characters.add(someone('Ann'))
		const sheet = useCharacter()
		await sheet.loadCharacter(id)
		const open = sheet.character!
		open.avatar = 'typed'
		await characters.change(id, one => void (one.name = 'Bea'))

		expect(sheet.character).toBe(open)
		expect(await characters.get(id)).toMatchObject({ name: 'Bea', avatar: 'typed' })
		expect(characters.openId.value).toBe(id)
	})

	it('waits for a character that is being opened', async () => {
		const { characters } = await hostOf()
		const { id } = await characters.add(someone('Ann'))
		const sheet = useCharacter()
		const opening = sheet.loadCharacter(id)
		const changing = characters.change(id, one => void (one.name = 'Bea'))
		await Promise.all([opening, changing])
		expect(sheet.character?.name).toBe('Bea')
		expect((await characters.get(id))?.name).toBe('Bea')
	})
})
