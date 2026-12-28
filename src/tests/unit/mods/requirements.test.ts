import { beforeEach, expect, it, vi } from 'vitest'
import db from '@/db/database'
import type { StoredMod } from '@/db/tables/mods'
import { dependentsOf } from '@/extensions/requirements'
import { settleRequirements } from '@/extensions/withRequirements'

vi.mock('@/mods/installService', () => ({ changeRegistryVersion: vi.fn(), installFromRegistry: vi.fn(), setEnabled: vi.fn() }))

const row = (id: string, needs: string[] = [], enabled = true): StoredMod => ({
	id,
	version: '1.0.0',
	source: 'registry',
	enabled,
	manifestJson: JSON.stringify({ id, dependencies: Object.fromEntries(needs.map(one => [one, '^1.0.0'])) }),
	bundleCode: '',
	translationsJson: '{}',
	sha256: '',
	sourceUrl: '',
	installedAt: 1,
	updatedAt: 1
})
const on = async () => (await db.mods.toArray()).filter(one => one.enabled).map(one => one.id)

beforeEach(async () => {
	localStorage.clear()
	await db.mods.clear()
})

it('finds what needs a mod, also through others, the outermost first', () => {
	const rows = [row('a@ai'), row('a@names', ['a@ai']), row('a@npc', ['a@names', 'a@ai']), row('a@dice')]
	expect(dependentsOf('a@ai', rows).map(one => one.id)).toEqual(['a@npc', 'a@names'])
	expect(dependentsOf('a@dice', rows)).toEqual([])
})

it('survives mods that need each other', () => {
	const rows = [row('a@one', ['a@two']), row('a@two', ['a@one'])]
	expect(dependentsOf('a@one', rows).map(one => one.id)).toEqual(['a@two'])
})

it('turns off at the start what was left on without a mod it needs, and remembers it', async () => {
	await db.mods.bulkAdd([row('a@ai', [], false), row('a@names', ['a@ai']), row('a@npc', ['a@names']), row('a@dice'), row('a@lost', ['a@gone'])])
	await settleRequirements()
	// Something that is not installed at all may be a built-in mod or one from a dev server: not decided here.
	expect(await on()).toEqual(['a@dice', 'a@lost'])
	expect(JSON.parse(localStorage.getItem('modsOffWith:a@ai')!).sort()).toEqual(['a@names', 'a@npc'])
	await settleRequirements()
	expect(JSON.parse(localStorage.getItem('modsOffWith:a@ai')!)).toHaveLength(2)
})
