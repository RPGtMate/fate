import { describe, expect, it } from 'vitest'
import { isNewer, readRelease } from '@/utils/helpers/appUpdate'

const sha = 'a'.repeat(64)
const file = { name: 'FateTable-table.19.apk', size: 30, digest: `sha256:${sha}`, browser_download_url: 'https://example.org/a.apk' }

describe('app updates', () => {
	it('compares every number of a version', () => {
		expect(isNewer('2.0.1-table.19', '2.0.1-table.18')).toBe(true)
		expect(isNewer('2.0.1-table.100', '2.0.1-table.99')).toBe(true)
		expect(isNewer('2.0.2', '2.0.1-table.18')).toBe(true)
		expect(isNewer('2.0.1-table.18', '2.0.1-table.18')).toBe(false)
		expect(isNewer('2.0.1-table.9', '2.0.1-table.18')).toBe(false)
	})

	it('takes the Android file of a release', () => {
		const release = readRelease({ tag_name: 'v2.0.1-table.19', body: ' News \n', assets: [{ name: 'x.dmg' }, file] })
		expect(release).toEqual({ version: '2.0.1-table.19', notes: 'News', url: file.browser_download_url, size: 30, sha256: sha })
	})

	it('refuses a release without a checksum, without https or without a file', () => {
		const of = (change: object) => readRelease({ tag_name: 'v3', assets: [{ ...file, ...change }] })
		expect(of({ digest: undefined })).toBeNull()
		expect(of({ browser_download_url: 'http://example.org/a.apk' })).toBeNull()
		expect(readRelease({ tag_name: 'v3', assets: [] })).toBeNull()
		expect(readRelease(null)).toBeNull()
	})
})
