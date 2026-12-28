import db from '@/db/database'
import { modsService } from '@/db/tables/mods'
import { installFromRegistry } from './installService'
import { modernize } from './rules/modernize'
import { LIBRARY_MOD } from './rules/rulesets'

/**
 * Up to version table.16 this app came with mods inside. Now they are in the Mod Store. What a phone already has stays, with all its data,
 * and gets its updates from there.
 */
const BASE = '/bundled-mods'
/** Even older ones, which other mods have replaced. */
const RETIRED = ['mypack@table', 'mypack@game', 'mypack@wifi', 'mypack@bluetooth', 'mypack@approaches', 'mypack@library']
const REPLACEMENTS = ['rpgtmate@multiplayer', LIBRARY_MOD, 'rpgtmate@approaches', 'rpgtmate@accelerated', 'rpgtmate@condensed']
/** Replacements that could not be installed yet, for example without a connection. */
const WANTED_KEY = 'modsStillWanted'

const readWanted = () => JSON.parse(localStorage.getItem(WANTED_KEY) ?? '[]') as string[]
function writeWanted(ids: string[]) {
	if (ids.length) localStorage.setItem(WANTED_KEY, JSON.stringify(ids))
	else localStorage.removeItem(WANTED_KEY)
}

/** Before the mods are loaded. */
export async function leaveBundledMods(): Promise<void> {
	try {
		const rows = (await modsService.getAll()).filter(row => row.sourceUrl.startsWith(BASE))
		if (!rows.length) return
		// A copy that the user installed by hand has another address and stays.
		const old = rows.filter(row => RETIRED.includes(row.id))
		for (const row of rows) {
			if (old.includes(row)) await modsService.delete(row.id)
			else await modsService.put({ ...row, source: 'registry', sourceUrl: '' })
		}
		if (!old.length) return
		const now = new Set((await modsService.getAll()).map(row => row.id))
		writeWanted(REPLACEMENTS.filter(id => !now.has(id)))
		await moveGames()
		await db.characters.toCollection().modify(character => {
			modernize(character)
			character._modules[LIBRARY_MOD] ??= { version: '1.2.0', config: {} }
		})
	} catch (e) {
		console.error('[mods] the mods of an earlier version could not be moved', e)
	}
}

/** The multiplayer mod had another id before version table.14. Its games and the key of this phone go with it. */
async function moveGames(): Promise<void> {
	const [was, now] = ['mod:mypack@table:', 'mod:rpgtmate@multiplayer:']
	await db.transaction('rw', db.kv, async () => {
		const old = await db.kv.where('key').startsWith(was).toArray()
		if (!old.length) return
		if (!(await db.kv.where('key').startsWith(now).count())) await db.kv.bulkPut(old.map(one => ({ ...one, key: now + one.key.slice(was.length) })))
		await db.kv.bulkDelete(old.map(one => one.key))
	})
}

/** After the store has been asked what it has. Tried at every start until all are here. */
export async function installWanted(): Promise<void> {
	for (const id of readWanted()) {
		const here = await modsService.get(id)
		if (here || (await installFromRegistry(id)).ok) writeWanted(readWanted().filter(one => one !== id))
	}
}
