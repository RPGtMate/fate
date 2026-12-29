import { beforeEach, expect, it, vi } from 'vitest'
import { modernize } from '@/mods/rules/modernize'
import { modsOf, rulesOf } from '@/mods/rules/rulesets'

vi.mock('@/mods/installService', () => ({ installFromRegistry: vi.fn() }))

import db from '@/db/database'
import { leaveBundledMods } from '@/mods/fromBundled'

beforeEach(async () => {
	localStorage.clear()
	await Promise.all([db.characters.clear(), db.mods.clear(), db.kv.clear()])
})

const old = () => ({
	name: 'Max',
	_modules: { 'mypack@approaches': { version: '0.2.0', config: { 'max-level': 5, 'free-stunts': 2 } }, 'mypack@library': { version: '0.1.1' } },
	'mypack@approaches.levels': { quick: 3 },
	'mypack@approaches.stunts': [{ id: '1', name: 'Me First' }]
})
const modern = {
	name: 'Max',
	_modules: {
		'rpgtmate@approaches': { version: '1.0.0', config: { 'max-level': 5 } },
		'rpgtmate@community-library': { version: '1.1.0', config: { 'free-stunts': 2 } }
	},
	'rpgtmate@approaches.levels': { quick: 3 },
	'rpgtmate@community-library.stunts': [{ id: '1', name: 'Me First' }]
}

it('moves approaches and their stunts to the new mods, once', () => {
	const doc = modernize(old())
	expect(doc).toEqual(modern)
	expect(modernize(doc)).toEqual(modern)
	expect(modernize({ name: 'x' })).toEqual({ name: 'x' })
})

const row = (id: string, sourceUrl: string) => ({
	id,
	version: '1.0.0',
	source: 'url' as const,
	enabled: id !== 'rpgtmate@ai',
	manifestJson: '{}',
	bundleCode: 'x',
	translationsJson: '{}',
	sha256: '',
	sourceUrl,
	installedAt: 1,
	updatedAt: 1
})

it('keeps the mods that came with the app and lets the store look after them', async () => {
	await db.mods.bulkAdd([row('rpgtmate@ai', '/bundled-mods/ai'), row('someone@else', 'https://example.org/x')])
	await db.characters.bulkAdd([{ name: 'Ann', _modules: { 'sonder@core-skills': { version: '1.0.0' } } }] as never[])
	await leaveBundledMods()
	expect((await db.mods.toArray()).map(({ id, source, enabled, sourceUrl }) => [id, source, enabled, sourceUrl])).toEqual([
		['rpgtmate@ai', 'registry', false, ''],
		['someone@else', 'url', true, 'https://example.org/x']
	])
	expect(Object.keys((await db.characters.toArray())[0]!._modules)).toEqual(['sonder@core-skills'])
	expect(localStorage.getItem('modsStillWanted')).toBeNull()
})

it('replaces the oldest ones, once', async () => {
	await db.mods.add(row('mypack@table', '/bundled-mods/table'))
	await db.kv.put({ key: 'mod:mypack@table:game:1', value: 'a game' })
	await db.characters.bulkAdd([old()] as never[])
	await leaveBundledMods()
	expect(await db.mods.count()).toBe(0)
	expect((await db.characters.toArray())[0]).toMatchObject(modern)
	expect((await db.kv.get('mod:rpgtmate@multiplayer:game:1'))?.value).toBe('a game')
	expect(JSON.parse(localStorage.getItem('modsStillWanted')!)).toHaveLength(5)
})

it('knows which mods make which rules', () => {
	const all = ['sonder@core-skills', 'sonder@core-stunts', 'sonder@core-stress']
		.map(id => ({ id, core: true }))
		.concat(
			['rpgtmate@community-library', 'rpgtmate@approaches', 'rpgtmate@accelerated', 'rpgtmate@condensed', 'sonder@inventory'].map(id => ({ id, core: false }))
		)
	expect(modsOf('core', false, all)).toEqual(['sonder@core-skills', 'sonder@core-stunts', 'sonder@core-stress', 'rpgtmate@community-library'])
	expect(modsOf('accelerated', true, all)).toEqual(['sonder@core-stress', 'rpgtmate@community-library', 'rpgtmate@approaches', 'rpgtmate@accelerated'])
	for (const rules of ['core', 'accelerated', 'condensed'] as const)
		for (const approaches of [true, false]) expect(rulesOf(modsOf(rules, approaches, all))).toEqual({ rules, approaches })
})
