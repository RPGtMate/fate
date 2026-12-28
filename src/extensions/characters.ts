import { computed, watch } from 'vue'
import type { FateExtensionCharacters } from '@fate-app/mod-types'
import type { Character } from '@/types'
import { version } from '../../package.json'
import db from '@/db/database'
import characterService from '@/service/character.service'
import useCharacter from '@/store/useCharacter'
import { clone } from '@/utils/helpers/clone'

type Listener = (id: number, character: Character | undefined) => void
const listeners = new Set<Listener>()

function tell(id: number, character: Character | undefined): void {
	for (const listener of listeners) {
		try {
			listener(id, character && clone(character))
		} catch (e) {
			console.error('[extensions] a listener for characters failed', e)
		}
	}
}

// The table itself tells about changes, so nothing in the app's own services has to.
db.characters.hook('creating', function (_key, character, transaction) {
	this.onsuccess = id => transaction.on('complete', () => tell(id, { ...character, id }))
})
db.characters.hook('updating', function (_changes, id, _character, transaction) {
	this.onsuccess = character => transaction.on('complete', () => tell(id, character))
})
db.characters.hook('deleting', (id, _character, transaction) => {
	transaction.on('complete', () => tell(id, undefined))
})

/**
 * Changes any character. The open one is changed where it is, together with what was typed and not saved yet; a character that is being
 * opened right now is waited for, because opening ends with a save.
 */
async function change(id: number, edit: (character: Character) => void): Promise<Character | undefined> {
	const sheet = useCharacter()
	while (!sheet.isLoaded) {
		await new Promise<void>(resolve => {
			const stop = watch(
				() => sheet.isLoaded,
				() => {
					stop()
					resolve()
				}
			)
		})
	}
	if (sheet.character?.id === id) {
		edit(sheet.character)
		await characterService.updateCharacter(sheet.character)
		return clone(sheet.character)
	}
	return db.transaction('rw', db.characters, async () => {
		const character = await db.characters.get(id)
		if (character) {
			edit(character)
			await db.characters.put(clone(character))
		}
		return character
	})
}

/** Call it only once the app is mounted: the character store starts itself in a component. */
export function extensionCharacters(): FateExtensionCharacters {
	const sheet = useCharacter()
	return Object.freeze({
		openId: computed(() => sheet.character?.id),
		list: () => characterService.getCharacters(),
		get: (id: number) => characterService.getCharacter(id),
		add: (character: Omit<Character, 'id'>) => characterService.createCharacter({ _version: version, ...clone(character) } as Character),
		remove: (id: number) => sheet.removeCharacter(id),
		change,
		onChange(listener: Listener) {
			listeners.add(listener)
			return () => void listeners.delete(listener)
		}
	})
}
