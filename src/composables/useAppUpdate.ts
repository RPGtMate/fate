import { alertController, loadingController } from '@ionic/vue'
import i18n from '@/i18n'
import usePolicy from '@/composables/usePolicy'
import { type AppRelease, canUpdate, findUpdate, installUpdate, wantsUpdates } from '@/utils/helpers/appUpdate'
import { showErrorToast, showSuccessToast } from '@/utils/helpers/toast'

const { t } = i18n.global
let busy = false

async function wanted(release: AppRelease): Promise<boolean> {
	const alert = await alertController.create({
		header: t('settings.about-app.update.available', { value: release.version }),
		message: [release.notes, `${Math.max(1, Math.round(release.size / 1e6))} MB`].filter(Boolean).join('\n\n'),
		cssClass: 'app-update-alert',
		htmlAttributes: { 'data-testid': 'app-update-alert' },
		buttons: [
			{ text: t('settings.about-app.update.later'), role: 'cancel' },
			{ text: t('common.actions.update'), role: 'confirm' }
		]
	})
	await alert.present()
	return (await alert.onDidDismiss()).role === 'confirm'
}

async function load(release: AppRelease) {
	const text = (value: number) => t('settings.about-app.update.loading', { value })
	const loading = await loadingController.create({ message: text(0) })
	await loading.present()
	try {
		await installUpdate(release, percent => (loading.message = text(percent)))
	} catch (error) {
		console.error(error)
		showErrorToast('settings.about-app.update.failed')
	} finally {
		await loading.dismiss()
	}
}

export default function useAppUpdate() {
	const { isPolicyAccepted, isPolicyOutdated } = usePolicy()
	/** At each start; `asked` by the button in the settings, so it answers also when there is nothing new. */
	async function lookForUpdate(asked = false) {
		if (busy || !canUpdate()) return
		if (!asked && (!wantsUpdates() || !isPolicyAccepted.value || isPolicyOutdated.value)) return
		busy = true
		try {
			const release = await findUpdate()
			if (!release) {
				if (asked) showSuccessToast('settings.about-app.update.none')
			} else if (await wanted(release)) await load(release)
		} catch (error) {
			console.warn('No answer about updates', error)
			if (asked) showErrorToast('settings.about-app.update.offline')
		} finally {
			busy = false
		}
	}
	return { lookForUpdate }
}
