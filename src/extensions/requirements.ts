import semver from 'semver'
import i18n from '@/i18n'
import { ModRegistry } from '@/mods/modRegistry'

/** The mods that a mod with the `extension` capability needs and that are not on this device, too old or turned off. Other mods are checked per character, as before. */
export function missingRequirements(manifest: Record<string, unknown>): { error: string; needs: string[] } | undefined {
	if (!Array.isArray(manifest.capabilities) || !manifest.capabilities.includes('extension')) {
		return undefined
	}
	const needs = Object.entries((manifest.dependencies ?? {}) as Record<string, string>)
		.filter(([id, range]) => {
			const found = ModRegistry.get(id)
			return found?.status !== 'loaded' || !semver.satisfies(found.manifest.version, range)
		})
		.map(([id]) => id)
	return needs.length ? { error: i18n.global.t('errors.module.missingDependencies', { modules: needs.join(', ') }), needs } : undefined
}
