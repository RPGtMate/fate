import semver from 'semver'
import i18n from '@/i18n'
import { ModRegistry } from '@/mods/modRegistry'
import type { StoredMod } from '@/db/tables/mods'

const dependenciesOf = (manifest: Record<string, unknown>) => Object.entries((manifest.dependencies ?? {}) as Record<string, string>)

export function manifestOf(row: Pick<StoredMod, 'manifestJson'>): Record<string, unknown> {
	try {
		return JSON.parse(row.manifestJson) as Record<string, unknown>
	} catch {
		return {}
	}
}

/** The mods that this one needs and that are not on this device, too old or turned off. */
export function missingRequirements(manifest: Record<string, unknown>): { error: string; needs: string[] } | undefined {
	const needs = dependenciesOf(manifest)
		.filter(([id, range]) => {
			const found = ModRegistry.get(id)
			return found?.status !== 'loaded' || !semver.satisfies(found.manifest.version, range)
		})
		.map(([id]) => id)
	return needs.length ? { error: i18n.global.t('errors.module.missingDependencies', { modules: needs.join(', ') }), needs } : undefined
}

/** Every mod of `rows` that needs `id`, also through others; the ones nobody needs come first. */
export function dependentsOf(id: string, rows: StoredMod[]): StoredMod[] {
	const found = new Map<string, StoredMod>()
	const look = (one: string) => {
		for (const row of rows) {
			if (row.id === id || !dependenciesOf(manifestOf(row)).some(([other]) => other === one)) continue
			const again = found.delete(row.id)
			found.set(row.id, row)
			if (!again) look(row.id)
		}
	}
	look(id)
	return [...found.values()].reverse()
}

/** The mods that are on although one they need is installed and off. This could happen up to version table.16. */
export function leftWithoutRequirements(rows: StoredMod[]): StoredMod[] {
	const off = rows.filter(row => !row.enabled)
	return rows.filter(row => row.enabled && off.some(one => dependentsOf(one.id, rows).includes(row)))
}
