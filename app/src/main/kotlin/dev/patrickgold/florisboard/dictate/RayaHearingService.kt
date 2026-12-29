package dev.patrickgold.florisboard.dictate

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.os.SharedMemory
import android.os.SystemClock
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.os.BundleCompat
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.dictate.provider.LocalModelActivation
import dev.patrickgold.florisboard.dictate.provider.LocalModelCatalog
import dev.patrickgold.florisboard.dictate.provider.LocalModelManager
import dev.patrickgold.florisboard.dictate.provider.LocalTranscriptionProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteOrder

/**
 * The speech models of this keyboard for Raya, the voice assistant of the same owner. She understands only Russian,
 * English and Ukrainian by herself; in a talk with a Czech she hands a phrase over and gets its words back, and nothing
 * of it is kept. She also reads the Russian model from here, so that the phone does not hold it twice. She is known by
 * her certificate, others get no answer. The words between the two are in docs/raya-hearing.md.
 */
class RayaHearingService : Service() {
    private val prefs by FlorisPreferenceStore
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val turn = Mutex()
    private val door = Messenger(Handler(Looper.getMainLooper()) { asked(it); true })

    override fun onBind(intent: Intent): IBinder = door.binder

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun asked(message: Message) {
        val back = message.replyTo ?: return
        if (Build.VERSION.SDK_INT < 28 || !Raya.isShe(this, message.sendingUid)) {
            Log.w(TAG, "a stranger asks: ${message.sendingUid}")
            return
        }
        val number = message.arg1
        val data = message.data
        when (message.what) {
            HELLO -> scope.launch { hello(back, number, data) }
            HEAR -> scope.launch { turn.withLock { hear(back, number, data) } }
            MODEL -> scope.launch { model(back, number) }
        }
    }

    /** The model that writes down all [languages] of a talk, or null while there is none on the phone. */
    private fun modelFor(languages: String?): String? =
        LocalModelActivation.forTalk(languages.orEmpty().split(',').filter { it.isNotBlank() }) { LocalModelManager.isInstalled(this, it) }

    private suspend fun hello(back: Messenger, number: Int, data: Bundle) {
        val model = withContext(Dispatchers.IO) { modelFor(data.getString(LANGUAGES)) }
        back.tell(STATE, number) {
            putInt("version", VERSION)
            putBoolean(READY, model != null)
            putString(LANGUAGES, model?.let { LocalModelCatalog.byId(it) }?.languages.orEmpty().joinToString(","))
        }
        if (model != null && data.getBoolean(WARM)) provider(this, model).preload(null)
    }

    @RequiresApi(28)
    private suspend fun hear(back: Messenger, number: Int, data: Bundle) {
        try {
            val phrase = BundleCompat.getParcelable(data, SOUND, SharedMemory::class.java)?.use { phraseOf(it, data.getInt(SAMPLES)) }
                ?: return back.tell(FAILED, number) { putString(WHY, "sound") }
            val model = withContext(Dispatchers.IO) { modelFor(data.getString(LANGUAGES)) }
                ?: return back.tell(FAILED, number) { putString(WHY, "model") }
            val began = SystemClock.elapsedRealtime()
            val text = provider(this, model).hear(phrase, null)
            Log.i(TAG, "${phrase.size / 16} ms of speech in ${SystemClock.elapsedRealtime() - began} ms, $model")
            back.tell(DONE, number) { putString(TEXT, text) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "not heard", e)
            back.tell(FAILED, number) { putString(WHY, "broken") }
        }
    }

    @RequiresApi(27)
    private fun phraseOf(sound: SharedMemory, samples: Int): FloatArray? {
        if (samples !in 1..minOf(MOST_SAMPLES, sound.size / 2)) return null
        val bytes = sound.mapReadOnly()
        try {
            val pcm = bytes.order(ByteOrder.nativeOrder()).asShortBuffer()
            return FloatArray(samples) { pcm.get(it) / 32768f }
        } finally {
            SharedMemory.unmap(bytes)
        }
    }

    private suspend fun model(back: Messenger, number: Int) {
        val id = LocalModelCatalog.GIGAAM_DEV_RU_EN.id
        val file = withContext(Dispatchers.IO) {
            if (!LocalModelManager.isInstalled(this@RayaHearingService, id)) null
            else runCatching {
                val weights = File(LocalTranscriptionProvider.modelDir(this@RayaHearingService, id), LocalTranscriptionProvider.WEIGHTS)
                ParcelFileDescriptor.open(weights, ParcelFileDescriptor.MODE_READ_ONLY)
            }.getOrNull()
        }
        if (file == null) back.tell(FAILED, number) { putString(WHY, "model") }
        else file.use { back.tell(WEIGHTS, number) { putParcelable(FILE, it) } }
    }

    private fun provider(context: Context, model: String): LocalTranscriptionProvider {
        LocalTranscriptionProvider.setIdleUnloadMillis(prefs.dictate.localModelUnloadMinutes.get() * 60_000L)
        return LocalTranscriptionProvider(LocalTranscriptionProvider.modelDir(context, model))
    }

    private fun Messenger.tell(what: Int, number: Int, fill: Bundle.() -> Unit) {
        try {
            send(Message.obtain(null, what, number, 0).apply { data = Bundle().apply(fill) })
        } catch (e: RemoteException) {
            Log.i(TAG, "she does not wait any more")
        }
    }

    private companion object {
        const val TAG = "RayaHearing"
        const val VERSION = 1

        const val HELLO = 1
        const val HEAR = 2
        const val MODEL = 3
        const val STATE = 11
        const val WEIGHTS = 12
        const val DONE = 13
        const val FAILED = 14

        const val LANGUAGES = "languages"
        const val WARM = "warm"
        const val READY = "ready"
        const val SOUND = "sound"
        const val SAMPLES = "samples"
        const val TEXT = "text"
        const val FILE = "file"
        const val WHY = "why"

        /** A minute: a phrase of a talk is far shorter. */
        const val MOST_SAMPLES = 16_000 * 60
    }
}
