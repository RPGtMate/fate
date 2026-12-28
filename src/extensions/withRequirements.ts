import { alertController } from '@ionic/vue'
import i18n from '@/i18n'
import { modsService } from '@/db/tables/mods'
import { getIndex } from '@/mods/registryClient'
import { changeRegistryVersion, installFromRegistry, type InstallOutcome } from '@/mods/installService'

/** For the Mod Store: runs `install`, and if it failed only because other mods are missing, offers to install those first. */
export async function withRequirements(install: () => Promise<InstallOutcome>, agreed = false): Promise<InstallOutcome> {
	const result = await install()
	if (result.ok || !result.needs) {
		return result
	}
	const { index } = await getIndex()
	const entries = result.needs.map(id => index?.mods.find(mod => mod.id === id))
	if (entries.some(entry => !entry)) {
		return result
	}
	const { t, locale } = i18n.global
	const names = entries.map(entry => (entry!.strings[locale.value] ?? entry!.strings.en)?.name ?? entry!.id)
	if (!agreed && !(await confirm(t('errors.module.missingDependencies', { modules: names.join(', ') }), t('settings.mods.detail.install')))) {
		return result
	}
	for (const id of result.needs) {
		const known = await modsService.get(id)
		const outcome = await withRequirements(() => (known ? changeRegistryVersion(id) : installFromRegistry(id)), true)
		if (!outcome.ok) return outcome
	}
	return install()
}

async function confirm(message: string, action: string): Promise<boolean> {
	const alert = await alertController.create({
		message,
		htmlAttributes: { 'data-testid': 'requirements-alert' },
		buttons: [
			{ text: i18n.global.t('common.actions.cancel'), role: 'cancel' },
			{ text: action, role: 'confirm' }
		]
	})
	await alert.present()
	return (await alert.onDidDismiss()).role === 'confirm'
}
