package dev.patrickgold.florisboard.lib.update

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.FlorisPreferenceModel
import dev.patrickgold.florisboard.app.settings.search.settingsSearchAnchor
import dev.patrickgold.jetpref.datastore.ui.Preference
import dev.patrickgold.jetpref.datastore.ui.PreferenceUiScope
import dev.patrickgold.jetpref.datastore.ui.SwitchPreference
import org.florisboard.lib.compose.FlorisWarningCard
import org.florisboard.lib.compose.stringRes

/** What a tap does in each state: look, install, or nothing while one of the two is going on. */
@Composable
private fun AppUpdates.State.action(): (() -> Unit)? {
    val context = LocalContext.current
    return when (this) {
        is AppUpdates.State.Available -> ({ AppUpdates.install(context, release) })
        is AppUpdates.State.Failed -> ({ if (release != null) AppUpdates.install(context, release) else AppUpdates.check() })
        AppUpdates.State.Idle, AppUpdates.State.UpToDate -> ({ AppUpdates.check() })
        else -> null
    }
}

@Composable
private fun AppUpdates.State.text(): String = when (this) {
    AppUpdates.State.Idle -> stringRes(R.string.update__check_summary)
    AppUpdates.State.Checking -> stringRes(R.string.update__checking)
    AppUpdates.State.UpToDate -> stringRes(R.string.update__up_to_date)
    is AppUpdates.State.Available ->
        stringRes(R.string.update__available, "version" to release.versionName) + ". " + stringRes(R.string.update__tap_to_install)
    is AppUpdates.State.Downloading -> stringRes(R.string.update__downloading, "percent" to percent)
    is AppUpdates.State.Installing -> stringRes(R.string.update__installing)
    is AppUpdates.State.Failed ->
        stringRes(if (release != null) R.string.update__install_failed else R.string.update__check_failed)
}

/** The two rows of the About screen. */
@Composable
fun PreferenceUiScope<FlorisPreferenceModel>.UpdatePreferences() {
    val state by AppUpdates.state.collectAsState()
    val action = state.action()
    Preference(
        icon = Icons.Default.SystemUpdate,
        modifier = Modifier.settingsSearchAnchor("ext__check_updates__title"),
        title = stringRes(R.string.ext__check_updates__title),
        summary = state.text(),
        onClick = { action?.invoke() },
    )
    SwitchPreference(
        prefs.internal.updateCheckEnabled,
        modifier = Modifier.settingsSearchAnchor("update__daily__label"),
        title = stringRes(R.string.update__daily__label),
        summary = stringRes(R.string.update__daily__summary),
    )
}

/** On the home screen only once there is something to install, and until it is installed. */
@Composable
fun UpdateCard() {
    val context = LocalContext.current
    LaunchedEffect(Unit) { AppUpdates.checkDaily(context) }
    val state by AppUpdates.state.collectAsState()
    val shown = when (val s = state) {
        is AppUpdates.State.Available, is AppUpdates.State.Downloading, is AppUpdates.State.Installing -> true
        is AppUpdates.State.Failed -> s.release != null
        else -> false
    }
    if (!shown) return
    val action = state.action()
    FlorisWarningCard(
        modifier = Modifier.padding(8.dp),
        showIcon = false,
        text = state.text(),
        onClick = { action?.invoke() },
    )
}
