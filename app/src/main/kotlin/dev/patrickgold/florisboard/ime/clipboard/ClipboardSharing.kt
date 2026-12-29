package dev.patrickgold.florisboard.ime.clipboard

import android.content.Context
import android.os.Build
import dev.patrickgold.florisboard.dictate.clipboard.ClipboardLink
import dev.patrickgold.florisboard.dictate.clipboard.SharedClip
import dev.patrickgold.florisboard.dictate.clipboard.SharedClipboard
import dev.patrickgold.florisboard.ime.clipboard.provider.ClipboardItem
import dev.patrickgold.florisboard.ime.clipboard.provider.ItemType
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/**
 * Keeps the keyboard's clipboard and the computer's the same, once a link joins the two ([ClipboardLink]).
 * The link opens everything that is copied, so it stays out of backups and of the exported settings.
 */
class ClipboardSharing(
    context: Context,
    private val scope: CoroutineScope,
    private val received: (List<SharedClip>) -> Unit,
) {
    private val linkFile = File(context.noBackupFilesDir, "clipboard-link")
    private val cursorFile = File(context.noBackupFilesDir, "clipboard-cursor")
    @Volatile
    private var clipboard: SharedClipboard? = null
    @Volatile
    private var visible = false

    private val _host = MutableStateFlow<String?>(null)

    /** Where the relay is, or null when nothing is shared. */
    val host = _host.asStateFlow()
    private val _state = MutableStateFlow(SharedClipboard.State.IDLE)
    val state = _state.asStateFlow()

    /** Picks up the link of last time. Its file cannot be read before the phone has been unlocked once. */
    fun load() {
        scope.launch {
            val link = runCatching { linkFile.readText() }.getOrNull()?.let(ClipboardLink::parse)
            synchronized(this@ClipboardSharing) {
                if (link != null && clipboard == null && linkFile.exists()) start(link)
            }
        }
    }

    fun connect(link: ClipboardLink) {
        scope.launch {
            linkFile.writeText(link.toString())
            // Another relay counts from the beginning, and what was copied before is not for this one.
            cursorFile.delete()
            start(link)
        }
    }

    @Synchronized
    fun disconnect() {
        clipboard?.stop()
        clipboard = null
        linkFile.delete()
        cursorFile.delete()
        _host.value = null
        _state.value = SharedClipboard.State.IDLE
    }

    fun setVisible(now: Boolean) {
        visible = now
        clipboard?.setVisible(now)
    }

    /** Something was copied on this phone. */
    fun copied(item: ClipboardItem) {
        val text = item.text ?: return
        if (item.type != ItemType.TEXT || item.isSensitive || text.isBlank() || text.length > MAX_LENGTH) return
        // The link itself, copied to be put into the settings: whoever has it can read everything.
        if (ClipboardLink.PREFIX in text) return
        clipboard?.send(text, item.creationTimestampMs)
    }

    @Synchronized
    private fun start(link: ClipboardLink) {
        clipboard?.stop()
        _host.value = link.host
        _state.value = SharedClipboard.State.IDLE
        clipboard = SharedClipboard(link, OkHttpClient.Builder().followRedirects(false).build(), Build.MODEL, Cursor(), received, { _state.value = it })
        clipboard?.setVisible(visible)
    }

    private inner class Cursor : SharedClipboard.Cursor {
        override var number: Long = runCatching { cursorFile.readText().toLong() }.getOrDefault(0L)
            set(value) {
                field = value
                runCatching { cursorFile.writeText(value.toString()) }
            }
    }

    companion object {
        private const val MAX_LENGTH = 32 * 1024

        /** A link that was opened from outside. It joins nothing before the user has said yes to it. */
        val offered = MutableStateFlow<ClipboardLink?>(null)
    }
}
