package dev.patrickgold.florisboard.dictate

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import dev.patrickgold.florisboard.FlorisImeService
import dev.patrickgold.florisboard.editorInstance
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The way to Raya, the voice assistant of the same owner, and back. */
internal object Raya {
    private const val APP = "com.davnozdu.openvision"
    private const val QUICK_SINCE = 198L
    private const val RELEASE = "https://github.com/davnozdu/raya/releases/tag/apk"
    private val certificate = "576be2d698f6832999fd17a2064aaaaa337461a05f22669855a8f676417f8738"
        .chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private val _here = MutableStateFlow(false)
    /** Whether she is on this phone, as [look] saw it last. */
    val here: StateFlow<Boolean> = _here

    /** She can open her microphone while the finger is still on the button. An older one would take that for the call itself. */
    @Volatile private var quick = false
    @Volatile private var touchedAt = 0L

    @Volatile private var answer: RayaAnswer? = null

    // The window of an earlier question is cleared away: Android would only bring it to the front, old text and all.
    private fun target() = Intent(Intent.ACTION_SEND).setClassName(APP, "$APP.AskRayaActivity")
        .setType("text/plain").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)

    fun available(context: Context): Boolean = runCatching {
        val pm = context.packageManager
        Build.VERSION.SDK_INT >= 31 &&
            pm.hasSigningCertificate(APP, certificate, PackageManager.CERT_INPUT_SHA256) &&
            pm.resolveActivity(target(), 0)?.activityInfo?.exported == true
    }.getOrDefault(false)

    /** Whether [uid] is she, by her key. */
    fun isShe(context: Context, uid: Int): Boolean = Build.VERSION.SDK_INT >= 28 && uid > 0 && runCatching {
        context.packageManager.hasSigningCertificate(uid, certificate, PackageManager.CERT_INPUT_SHA256)
    }.getOrDefault(false)

    /** Her own windows: what she writes is not for them. */
    fun isHers(app: String) = app == APP

    /** Asks the system anew; not for the main thread, so that no frame of the keyboard waits for it. */
    fun look(context: Context) {
        _here.value = available(context)
        quick = Build.VERSION.SDK_INT >= 28 &&
            runCatching { context.packageManager.getPackageInfo(APP, 0).longVersionCode >= QUICK_SINCE }.getOrDefault(false)
    }

    fun download(context: Context) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(RELEASE)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { Toast.makeText(context, RELEASE, Toast.LENGTH_LONG).show() }
    }

    /** The window for a question. [listen]: it hears the question at once. */
    fun ask(context: Context, selected: Boolean, listen: Boolean = false) {
        if (!available(context)) {
            FlorisImeService.launchSettings("settings/dictate")
            return
        }
        val text = if (selected) selection() else ""
        if (!fit(context, text)) return
        open(context, target().putExtra(Intent.EXTRA_TEXT, text).putExtra("$APP.LISTEN", listen).putExtra("$APP.REPLY", wayBack(context)))
    }

    private fun fit(context: Context, text: String): Boolean {
        if (text.length <= 24000 && !text.contains("dictator://clipboard/")) return true
        Toast.makeText(context, "Выберите более короткий текст без ссылок подключения", Toast.LENGTH_LONG).show()
        return false
    }

    /**
     * The voice assistant herself, about what is selected if there is something. The keyboard stays open and the app
     * under it in front: she hears, answers aloud and shows the answer in a small window. Pressed again, it ends the talk.
     */
    fun talk(context: Context, selected: Boolean) {
        if (!available(context)) {
            FlorisImeService.launchSettings("settings/dictate")
            return
        }
        val text = if (selected) selection() else ""
        if (!fit(context, text) || beside(context, text)) return
        // An older Raya, or one that may not hear yet: through a window of hers.
        if (text.isNotBlank()) {
            ask(context, selected = true, listen = true)
            return
        }
        open(
            context,
            Intent(Intent.ACTION_VOICE_COMMAND).setClassName(APP, "$APP.HeadsetAssistActivity")
                .putExtra("$APP.KEYBOARD", true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION),
        )
    }

    /** The finger is on the button: a tenth of a second is won for her microphone. If nothing comes of it, she closes it again. */
    fun touch(context: Context) {
        touchedAt = SystemClock.elapsedRealtime()
        if (quick) beside(context, null)
    }

    /** Android gives her the microphone because it is the keyboard on the screen that starts her. [text]: null while only the finger is down. */
    private fun beside(context: Context, text: String?): Boolean {
        if (Build.VERSION.SDK_INT < 31 ||
            context.checkSelfPermission("$APP.permission.KEYBOARD") != PackageManager.PERMISSION_GRANTED ||
            context.packageManager.checkPermission(Manifest.permission.RECORD_AUDIO, APP) != PackageManager.PERMISSION_GRANTED
        ) return false
        val call = Intent(if (text == null) "$APP.READY" else "$APP.KEYBOARD").setClassName(APP, "$APP.AssistantService")
            .putExtra(Intent.EXTRA_TEXT, text).putExtra("$APP.TOUCHED", touchedAt)
        return runCatching { context.startForegroundService(call) != null }
            .onFailure { Log.w("Raya", "not started beside the app: $it") }
            .getOrDefault(false)
    }

    private fun selection() = FlorisImeService.currentInputConnection()?.getSelectedText(0)?.toString().orEmpty()

    private fun open(context: Context, intent: Intent) {
        runCatching { context.startActivity(intent) }
            .onFailure { Toast.makeText(context, "Не удалось открыть Раю", Toast.LENGTH_SHORT).show() }
    }

    /**
     * What she sends her answer back with when «Вставить в чат» is tapped. Only she gets it, it works once, and
     * it leads to a receiver no other app can reach. The app that is asked from travels inside it.
     */
    private fun wayBack(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 0,
        Intent(context, RayaAnswerReceiver::class.java)
            .putExtra(RayaAnswerReceiver.FROM, context.editorInstance().value.activeEditorPackage()),
        PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0),
    )

    fun answered(text: String, from: String?) {
        answer = RayaAnswer(text, from, SystemClock.elapsedRealtime())
        FlorisImeService.insertRayaAnswer()
    }

    /** The answer that waits for a field of [app], once; null while there is none. */
    fun takeAnswer(app: String?): String? {
        val waiting = answer ?: return null
        val now = SystemClock.elapsedRealtime()
        if (waiting.late(now)) answer = null
        if (!waiting.fits(app, now)) return null
        answer = null
        return waiting.text
    }
}

/**
 * She talks with her owner while a field is open under the keyboard: she may ask which app it is in, and write there what
 * she was told to write. An ordered broadcast, so that she learns at once whether it was done; nobody else is answered.
 */
class RayaFieldReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Who asks is known since Android 14, and only when the asker lets it be known.
        if (!isOrderedBroadcast || Build.VERSION.SDK_INT < 34 || !Raya.isShe(context, sentFromUid)) return
        if (intent.hasExtra(WORDS)) {
            words(context, intent)
            return
        }
        val app = FlorisImeService.fieldForRaya() ?: return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)
        if (text != null && !FlorisImeService.writeForRaya(text, instead = intent.getBooleanExtra(INSTEAD, false))) return
        setResult(Activity.RESULT_OK, app, null)
    }

    /** The two know the same names and words, see [SharedWords]. */
    private fun words(context: Context, intent: Intent) {
        fun list(name: String) = intent.getStringArrayListExtra(name).orEmpty().take(100).map { it.take(48) }
        val app = context.applicationContext
        val answer = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val all = withTimeoutOrNull(4_000) { SharedWords.exchange(app, list(WORDS), list(FORGET)) }
                if (all != null) answer.setResult(Activity.RESULT_OK, null, Bundle().apply { putStringArrayList(WORDS, ArrayList(all)) })
            } catch (e: Exception) {
                Log.w("Raya", "the words were not exchanged: $e")
            } finally {
                answer.finish()
            }
        }
    }

    private companion object {
        /** In the place of what she wrote last. */
        const val INSTEAD = "instead"

        /** What she was taught, and in the answer all there are. */
        const val WORDS = "words"
        const val FORGET = "forget"
    }
}

/** An answer on its way back into the app it was asked from. */
internal class RayaAnswer(val text: String, private val from: String?, private val at: Long) {
    fun late(now: Long) = now - at > WAIT_MS
    fun fits(app: String?, now: Long) = text.isNotEmpty() && app != null && app == from && !late(now)

    companion object {
        /** So long it waits for the field to be touched again; after that it would come as a surprise. */
        const val WAIT_MS = 120_000L
    }
}

class RayaAnswerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Raya.answered(intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty(), intent.getStringExtra(FROM))
    }

    internal companion object {
        const val FROM = "from"
    }
}
