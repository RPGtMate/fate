import type { CharacterModules } from '@/types'
import { getSheetModules } from '@/mods/getSheetModules'
import { LIBRARY_MOD } from '@/mods/rules/rulesets'

/**
 * Retrieves the configuration for core modules and the library of ready aspects and stunts.
 *
 * @returns {CharacterModules} The configuration object for core modules.
 */
export function getCoreModulesConfig(): CharacterModules {
	const coreModules: CharacterModules = {}
	for (const module of getSheetModules().values()) {
		if (module.tags.includes('core') || module.id === LIBRARY_MOD) {
			coreModules[module.id] = {
				config: {},
				version: module.version
			}
		}
	}
	return coreModules
}
