import { defineFateMod } from '@fate-app/mod-types'
import { flaskOutline } from 'ionicons/icons'
import { setup } from './src/state'
import Tab from './src/Tab.vue'
import Settings from './src/Settings.vue'
import Section from './src/Section.vue'

export default defineFateMod({
	extension: {
		pages: [
			{ id: 'main', place: 'tab', title: 't.tab', icon: flaskOutline, component: Tab },
			{ id: 'settings', place: 'settings', title: 't.settings', icon: flaskOutline, component: Settings },
			{ id: 'section', place: 'sheet', title: 't.name', icon: flaskOutline, component: Section }
		],
		setup
	}
})
