import { Capacitor, registerPlugin, type PluginListenerHandle } from '@capacitor/core'
import { App as CapApp } from '@capacitor/app'

/** Address of latest.json, in the form of a GitHub release. A build without it never looks for updates (stores do that themselves). */
const ADDRESS = (import.meta.env.VITE_APP_UPDATES as string | undefined) || ''
const STORAGE_KEY = 'appUpdates'

export interface AppRelease {
	version: string
	notes: string
	url: string
	size: number
	sha256: string
}

interface AppUpdatePlugin {
	/** Loads the file, compares size and checksum, and hands it to Android, which asks the user. */
	install(options: { url: string; size: number; sha256: string }): Promise<void>
	addListener(event: 'progress', listener: (data: { percent: number }) => void): Promise<PluginListenerHandle>
}

const AppUpdate = registerPlugin<AppUpdatePlugin>('AppUpdate')

export const canUpdate = () => !!ADDRESS && Capacitor.getPlatform() === 'android'
export const wantsUpdates = () => localStorage.getItem(STORAGE_KEY) !== 'false'
export const setWantsUpdates = (on: boolean) => localStorage.setItem(STORAGE_KEY, String(on))

/** 2.0.1-table.19 is newer than 2.0.1-table.18; all numbers count, from left to right. */
export function isNewer(there: string, here: string): boolean {
	const [a, b] = [there, here].map(version => (version.match(/\d+/g) ?? []).map(Number)) as [number[], number[]]
	for (let i = 0; i < Math.max(a.length, b.length); i++) {
		const difference = (a[i] ?? 0) - (b[i] ?? 0)
		if (difference) return difference > 0
	}
	return false
}

export function readRelease(data: unknown): AppRelease | null {
	const { tag_name, body, assets } = (data ?? {}) as { tag_name?: string; body?: string; assets?: Record<string, unknown>[] }
	const file = assets?.find(asset => String(asset.name).endsWith('.apk'))
	const url = String(file?.browser_download_url ?? '')
	const sha256 = /^sha256:([0-9a-f]{64})$/i.exec(String(file?.digest))?.[1]
	if (!tag_name || !file || !url.startsWith('https://') || !sha256) return null
	return { version: tag_name.replace(/^v/, ''), notes: (body ?? '').trim(), url, size: Number(file.size), sha256 }
}

/** The newer version, or null. Throws when the page does not answer. */
export async function findUpdate(): Promise<AppRelease | null> {
	const answer = await fetch(ADDRESS, { cache: 'no-store', signal: AbortSignal.timeout(20_000) })
	if (answer.status === 404) return null
	if (!answer.ok) throw new Error(`HTTP ${answer.status}`)
	const release = readRelease(await answer.json())
	return release && isNewer(release.version, (await CapApp.getInfo()).version) ? release : null
}

export async function installUpdate(release: AppRelease, onProgress: (percent: number) => void): Promise<void> {
	const listener = await AppUpdate.addListener('progress', ({ percent }) => onProgress(percent))
	try {
		await AppUpdate.install({ url: release.url, size: release.size, sha256: release.sha256 })
	} finally {
		await listener.remove()
	}
}
