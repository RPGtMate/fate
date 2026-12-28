import db from '@/db/database'

/** Where an extension's own entries are kept among the app's. Mod ids have no colon, so one id is never the start of another's. */
const prefixOf = (modId: string) => `mod:${modId}:`

export const extensionStore = (modId: string) =>
	Object.freeze({
		async get<T>(key: string): Promise<T | undefined> {
			return (await db.kv.get(prefixOf(modId) + key))?.value as T | undefined
		},
		/** All or nothing. An `undefined` value deletes the entry. */
		async set(entries: Record<string, unknown>): Promise<void> {
			const all = Object.entries(entries).map(([key, value]) => ({ key: prefixOf(modId) + key, value }))
			await db.transaction('rw', db.kv, async () => {
				await db.kv.bulkPut(all.filter(({ value }) => value !== undefined))
				await db.kv.bulkDelete(all.filter(({ value }) => value === undefined).map(({ key }) => key))
			})
		}
	})

/** Called when a mod is removed. */
export async function deleteExtensionStore(modId: string): Promise<void> {
	await db.kv.where('key').startsWith(prefixOf(modId)).delete()
}
