import { ref, shallowRef } from 'vue'
import type { Character, FateExtensionHost } from '@fate-app/mod-types'

export let host: FateExtensionHost
export const starts = ref(0)
export const characters = shallowRef<Character[]>([])

export async function setup(given: FateExtensionHost): Promise<void> {
	host = given
	starts.value = ((await host.store.get<number>('starts')) ?? 0) + 1
	await host.store.set({ starts: starts.value })

	const refresh = async () => {
		characters.value = await host.characters.list()
	}
	host.characters.onChange(refresh)
	await refresh()
	host.badge('main', starts.value === 1)
}
