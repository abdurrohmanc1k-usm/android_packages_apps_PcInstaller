package org.lineageos.pcinstaller

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.lifecycle.ViewModelProvider
import org.lineageos.pcinstaller.core.AddonSetup
import org.lineageos.pcinstaller.core.AddonSetupStage
import org.lineageos.pcinstaller.ui.AddonSetupScreen
import org.lineageos.pcinstaller.ui.PcInstallerTheme

/**
 * INSTALL_ADDON (README, "Add-ons from other apps"): installs one add-on of the online list for another app, the first
 * start setup's Google apps page. RESULT_OK once it is installed and waits for a restart; RESULT_CANCELED when the
 * person leaves before that, with EXTRA_ERROR when it failed.
 */
class AddonInstallActivity : ComponentActivity() {
    private lateinit var viewModel: AddonInstallViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val name = intent.getStringExtra(EXTRA_NAME).orEmpty()
        viewModel = ViewModelProvider(this)[AddonInstallViewModel::class.java]
        viewModel.load(name)
        // Back ends the page with a result, as "Not now" does.
        onBackPressedDispatcher.addCallback(this) { leave() }
        setContent {
            PcInstallerTheme {
                AddonSetupScreen(
                    viewModel,
                    onInstall = { viewModel.install(resources.configuration.locales[0].toLanguageTag()) },
                    onCancel = ::leave,
                    onRestart = ::restart,
                )
            }
        }
    }

    /** Back or "Not now": installed means RESULT_OK (it waits for a restart), else RESULT_CANCELED with the error when one stopped it. */
    private fun leave() {
        val state = viewModel.state.value
        viewModel.cancelDownload()
        val error = state.error?.takeIf { state.stage == AddonSetupStage.FAILED }?.let(AddonSetup::findResultCode)
        val result = Activity.RESULT_OK.takeIf { state.stage == AddonSetupStage.DONE } ?: Activity.RESULT_CANCELED
        setResult(result, error?.let { Intent().putExtra(EXTRA_ERROR, it) })
        finish()
    }

    private fun restart() {
        setResult(Activity.RESULT_OK)
        getSystemService(PowerManager::class.java).reboot(null)
    }

    companion object {
        const val ACTION_INSTALL_ADDON = "org.lineageos.pcinstaller.action.INSTALL_ADDON"
        const val EXTRA_NAME = "name"
        const val EXTRA_ERROR = "error"
    }
}
