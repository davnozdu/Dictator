package dev.patrickgold.florisboard.app.settings.dictate

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Spellcheck
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.FlorisPreferenceModel
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.app.settings.search.settingsSearchAnchor
import dev.patrickgold.florisboard.dictate.provider.DictationHelpers
import dev.patrickgold.florisboard.dictate.provider.LocalModelCatalog
import dev.patrickgold.florisboard.dictate.provider.LocalModelDownloads
import dev.patrickgold.florisboard.dictate.provider.LocalModelSpec
import dev.patrickgold.jetpref.datastore.model.PreferenceData
import dev.patrickgold.jetpref.datastore.model.collectAsState
import dev.patrickgold.jetpref.datastore.ui.Preference
import dev.patrickgold.jetpref.datastore.ui.PreferenceUiScope
import kotlinx.coroutines.launch
import org.florisboard.lib.compose.pluralsRes
import org.florisboard.lib.compose.stringRes

/** Cuts other voices out of the recording, and says how far it is with learning the user's own. */
@Composable
internal fun PreferenceUiScope<FlorisPreferenceModel>.OwnVoicePreference() {
    val context = LocalContext.current
    val prefs by FlorisPreferenceStore
    val enabled by prefs.dictate.ownVoiceOnly.collectAsState()
    val missing by DictationHelpers.dictationsMissing.collectAsState()
    val installed = isInstalled(LocalModelCatalog.SPEAKER)
    LaunchedEffect(installed) { DictationHelpers.readVoice(context) }
    val left = missing ?: 0
    HelperModelSwitch(
        pref = prefs.dictate.ownVoiceOnly,
        model = LocalModelCatalog.SPEAKER,
        icon = Icons.Default.RecordVoiceOver,
        anchor = "dictate__own_voice_title",
        title = stringRes(R.string.dictate__own_voice_title),
        summary = when {
            !enabled || !installed -> stringRes(R.string.dictate__own_voice_summary)
            left > 0 -> pluralsRes(R.plurals.dictate__own_voice_learning, left, "count" to "$left")
            else -> stringRes(R.string.dictate__own_voice_known)
        },
    )
    if (enabled && installed && left == 0) {
        Preference(
            icon = Icons.Default.Refresh,
            title = stringRes(R.string.dictate__own_voice_forget_title),
            summary = stringRes(R.string.dictate__own_voice_forget_summary),
            onClick = { DictationHelpers.forgetVoice(context) },
        )
    }
}

@Composable
internal fun PreferenceUiScope<FlorisPreferenceModel>.CorrectDictationPreference() {
    val prefs by FlorisPreferenceStore
    HelperModelSwitch(
        pref = prefs.dictate.correctDictation,
        model = LocalModelCatalog.CORRECTION,
        icon = Icons.Default.Spellcheck,
        anchor = "dictate__correct_dictation_title",
        title = stringRes(R.string.dictate__correct_dictation_title),
        summary = stringRes(R.string.dictate__correct_dictation_summary),
    )
}

@Composable
private fun isInstalled(model: LocalModelSpec): Boolean {
    val context = LocalContext.current
    val finished by LocalModelDownloads.installedTick.collectAsState()
    return remember(finished) { DictationHelpers.isInstalled(context, model) }
}

/** A switch that needs [model]: turning it on downloads the model first if it is not there. */
@Composable
private fun PreferenceUiScope<FlorisPreferenceModel>.HelperModelSwitch(
    pref: PreferenceData<Boolean>,
    model: LocalModelSpec,
    icon: ImageVector,
    anchor: String,
    title: String,
    summary: String,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val enabled by pref.collectAsState()
    val downloads by LocalModelDownloads.state.collectAsState()
    val installed = isInstalled(model)
    val download = downloads[model.id]
    val loading = download != null && download.error == null
    val toggle = {
        // The switch says what the user wants; it takes effect as soon as the model is there.
        val on = !(enabled && (installed || loading))
        if (on && !installed) {
            LocalModelDownloads.clearError(model.id)
            LocalModelDownloads.start(context, model)
        }
        if (!on && loading) LocalModelDownloads.cancel(model.id)
        scope.launch { pref.set(on) }
        Unit
    }
    Preference(
        icon = icon,
        modifier = Modifier.settingsSearchAnchor(anchor),
        title = title,
        summary = when {
            loading -> stringRes(R.string.dictate__smart_turn_downloading, "percent" to "${download.percent}")
            download != null -> stringRes(R.string.dictate__smart_turn_download_failed)
            else -> summary
        },
        trailing = {
            if (loading) {
                CircularProgressIndicator(progress = { download.percent / 100f })
            } else {
                Switch(checked = enabled && installed, onCheckedChange = null)
            }
        },
        onClick = toggle,
    )
}
