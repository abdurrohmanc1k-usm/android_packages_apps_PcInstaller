package org.lineageos.pcinstaller.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.util.Locale
import org.lineageos.pcinstaller.AddonInstallViewModel
import org.lineageos.pcinstaller.R
import org.lineageos.pcinstaller.core.AddonSetupStage
import org.lineageos.pcinstaller.core.AddonSetupState
import org.lineageos.pcinstaller.core.pickLanguage

/** INSTALL_ADDON's page: the add-on as the online list names it, its download and install, then a restart. */
@Composable
fun AddonSetupScreen(viewModel: AddonInstallViewModel, onInstall: () -> Unit, onCancel: () -> Unit, onRestart: () -> Unit) {
    val state by viewModel.state.collectAsState()
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.safeDrawingPadding().padding(32.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            AddonHeader(state)
            STAGE_BODIES.getValue(state.stage)(state)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { StageButtons(state, onInstall, onCancel, onRestart) }
        }
    }
}

@Composable
private fun AddonHeader(state: AddonSetupState) {
    val context = LocalContext.current
    val language = Locale.getDefault().language
    val addon = state.addon
    val title = addon?.let { pickLanguage(it.title, language).ifEmpty { it.name } } ?: stringResource(R.string.addon_setup_loading)
    Text(title, style = MaterialTheme.typography.headlineSmall)
    addon?.let { pickLanguage(it.description, language) }?.takeIf { it.isNotEmpty() }?.let { Hint(it) }
    addon?.let { Hint(stringResource(R.string.addon_setup_size, Texts.bytes(context, it.size))) }
}

/** What the page shows under the title at each stage. */
private val STAGE_BODIES: Map<AddonSetupStage, @Composable (AddonSetupState) -> Unit> = mapOf(
    AddonSetupStage.LOADING to { _ -> LinearProgressIndicator(Modifier.fillMaxWidth()) },
    AddonSetupStage.READY to { _ -> },
    AddonSetupStage.DOWNLOADING to { s -> DownloadBody(s) },
    AddonSetupStage.INSTALLING to { s -> InstallBody(s) },
    AddonSetupStage.DONE to { _ -> Note(stringResource(R.string.addon_setup_done)) },
    AddonSetupStage.FAILED to { s -> ErrorNote(s.error) },
)

@Composable
private fun DownloadBody(state: AddonSetupState) {
    val context = LocalContext.current
    val progress = state.download
    Text(stringResource(progress?.let { Texts.downloadPhase(it.phase) } ?: R.string.download_connecting))
    ProgressBar(progress?.fraction ?: 0f)
    progress?.let { Hint(Texts.downloadDetails(context, it)) }
}

@Composable
private fun InstallBody(state: AddonSetupState) {
    Text(stringResource(Texts.step(state.step)))
    ProgressBar(state.percent / 100f)
}

/** Install and Not now; Restart now once installed; nothing to press while it works. */
@Composable
private fun StageButtons(state: AddonSetupState, onInstall: () -> Unit, onCancel: () -> Unit, onRestart: () -> Unit) {
    val isWorking = state.stage == AddonSetupStage.DOWNLOADING || state.stage == AddonSetupStage.INSTALLING
    val isDone = state.stage == AddonSetupStage.DONE
    val canInstall = state.addon != null && (state.stage == AddonSetupStage.READY || state.stage == AddonSetupStage.FAILED)
    SecondaryButton(stringResource(R.string.addon_setup_later.takeIf { isDone } ?: R.string.addon_setup_skip), enabled = !isWorking || state.stage == AddonSetupStage.DOWNLOADING, onClick = onCancel)
    if (isDone) MainButton(stringResource(R.string.addon_setup_restart), icon = Icons.Rounded.PowerSettingsNew, onClick = onRestart)
    if (canInstall) MainButton(stringResource(R.string.addon_install), icon = Icons.Rounded.Download, onClick = onInstall)
}
