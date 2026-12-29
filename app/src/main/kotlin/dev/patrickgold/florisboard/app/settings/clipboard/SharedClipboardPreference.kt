package dev.patrickgold.florisboard.app.settings.clipboard

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.PasswordVisualTransformation
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.FlorisPreferenceModel
import dev.patrickgold.florisboard.app.settings.search.settingsSearchAnchor
import dev.patrickgold.florisboard.clipboardManager
import dev.patrickgold.florisboard.dictate.clipboard.ClipboardLink
import dev.patrickgold.florisboard.dictate.clipboard.SharedClipboard
import dev.patrickgold.florisboard.ime.clipboard.ClipboardSharing
import dev.patrickgold.jetpref.datastore.ui.Preference
import dev.patrickgold.jetpref.datastore.ui.PreferenceUiScope
import dev.patrickgold.jetpref.material.ui.JetPrefAlertDialog
import org.florisboard.lib.compose.florisDialogScroll
import org.florisboard.lib.compose.stringRes

/** Joins the keyboard's clipboard with the computer's, and says how that goes. */
@Composable
internal fun PreferenceUiScope<FlorisPreferenceModel>.SharedClipboardPreference() {
    val context = LocalContext.current
    val clipboardManager by context.clipboardManager()
    val sharing = clipboardManager.sharing
    val host by sharing.host.collectAsState()
    val state by sharing.state.collectAsState()
    val offered by ClipboardSharing.offered.collectAsState()
    var dialogOpen by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }

    LaunchedEffect(offered) {
        offered?.let {
            text = it.toString()
            dialogOpen = true
        }
    }

    Preference(
        icon = Icons.Default.Devices,
        modifier = Modifier.settingsSearchAnchor("pref__clipboard__shared__label"),
        title = stringRes(R.string.pref__clipboard__shared__label),
        summary = when {
            host == null -> stringRes(R.string.pref__clipboard__shared__summary_off)
            state == SharedClipboard.State.REFUSED -> stringRes(R.string.pref__clipboard__shared__summary_refused)
            state == SharedClipboard.State.UNREACHABLE -> stringRes(R.string.pref__clipboard__shared__summary_unreachable)
            else -> stringRes(R.string.pref__clipboard__shared__summary_on)
        },
        onClick = {
            // Whoever scanned the code with the camera has the link on the clipboard.
            text = clipboardManager.primaryClip?.text?.takeIf { ClipboardLink.parse(it) != null }.orEmpty()
            dialogOpen = true
        },
    )

    if (!dialogOpen) return
    val close = {
        dialogOpen = false
        ClipboardSharing.offered.value = null
    }
    val link = ClipboardLink.parse(text)
    if (host != null && link == null) {
        JetPrefAlertDialog(
            scrollModifier = florisDialogScroll(),
            title = stringRes(R.string.pref__clipboard__shared__label),
            confirmLabel = stringRes(R.string.pref__clipboard__shared__disconnect),
            onConfirm = {
                sharing.disconnect()
                close()
            },
            dismissLabel = stringRes(R.string.action__cancel),
            onDismiss = close,
        ) {
            Text(text = stringRes(R.string.pref__clipboard__shared__disconnect_message, "host" to host!!))
        }
        return
    }
    JetPrefAlertDialog(
        scrollModifier = florisDialogScroll(),
        title = stringRes(R.string.pref__clipboard__shared__label),
        confirmLabel = stringRes(R.string.pref__clipboard__shared__connect),
        confirmEnabled = link != null,
        onConfirm = {
            link?.let(sharing::connect)
            close()
        },
        dismissLabel = stringRes(R.string.action__cancel),
        onDismiss = close,
    ) {
        Column {
            Text(
                text = if (link != null) {
                    stringRes(R.string.pref__clipboard__shared__connect_message, "host" to link.host)
                } else {
                    stringRes(R.string.pref__clipboard__shared__link_message)
                },
            )
            OutlinedTextField(
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                value = text,
                visualTransformation = PasswordVisualTransformation(),
                onValueChange = { text = it },
                label = { Text(stringRes(R.string.pref__clipboard__shared__link)) },
                singleLine = true,
            )
        }
    }
}
