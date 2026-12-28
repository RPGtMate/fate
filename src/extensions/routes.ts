import type { RouteRecordRaw } from 'vue-router'

/** Inside `/tabs/`. The addresses are made by `pathOf` in index.ts. */
export const extensionRoutes: RouteRecordRaw[] = ['extension/:mod/:page', 'settings/extension/:mod/:page'].map(path => ({
	path,
	component: () => import('./ExtensionPage.vue')
}))
