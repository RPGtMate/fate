import { defineConfig } from 'vitest/config'
import path from 'path'

export default defineConfig({
	test: {
		globals: true,
		setupFiles: ['./vitest.setup.ts'],
		include: ['src/tests/unit/**/*.test.ts'],
		environment: 'jsdom',
		// From Node 25 on, Node has a localStorage of its own that hides the one of jsdom.
		execArgv: ['--no-experimental-webstorage']
	},
	resolve: {
		alias: {
			'@': path.resolve(__dirname, './src')
		}
	}
})
