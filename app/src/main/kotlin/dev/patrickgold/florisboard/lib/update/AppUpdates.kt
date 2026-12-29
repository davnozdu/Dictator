package dev.patrickgold.florisboard.lib.update

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.IntentCompat
import androidx.core.os.UserManagerCompat
import dev.patrickgold.florisboard.BuildConfig
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.FlorisAppActivity
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.florisboard.lib.android.stringRes
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Dictator is not in a store, so it looks for its own updates: the newest release of its GitHub
 * repository, once a day and whenever asked. Nothing is downloaded until the user says so, and nothing
 * but the request itself leaves the phone.
 *
 * Android only installs the package over this one when both carry the same signature, so the checksum
 * here guards against a damaged download, not against a forged one.
 */
object AppUpdates {
    private const val LATEST = "https://api.github.com/repos/davnozdu/Dictator/releases/latest"
    private const val CHANNEL = "app_updates"
    private const val NOTIFICATION_ID = 0x0D1C
    private val ASSET = Regex("""Dictator-.*-(\d+)\.apk""")

    data class Release(
        val versionCode: Int,
        val versionName: String,
        val url: String,
        val size: Long,
        val sha256: String,
    )

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(val release: Release) : State
        data class Downloading(val release: Release, val percent: Int) : State
        data class Installing(val release: Release) : State
        /** [release] is what could not be installed, null when the check itself failed. */
        data class Failed(val release: Release?) : State
    }

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var job: Job? = null

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    /**
     * The release GitHub describes in [json], or null when it carries no APK of ours. The version code
     * is in the file's name, because GitHub knows tags and not Android's version codes.
     */
    internal fun parse(json: String): Release? {
        val root = Json.parseToJsonElement(json).jsonObject
        for (element in root["assets"]?.jsonArray.orEmpty()) {
            val asset = element.jsonObject
            fun text(key: String) = asset[key]?.jsonPrimitive?.contentOrNull
            val code = ASSET.matchEntire(text("name") ?: continue)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            return Release(
                versionCode = code,
                versionName = root["tag_name"]?.jsonPrimitive?.contentOrNull?.removePrefix("v") ?: continue,
                url = text("browser_download_url") ?: continue,
                size = asset["size"]?.jsonPrimitive?.longOrNull ?: continue,
                sha256 = text("digest")?.removePrefix("sha256:") ?: continue,
            )
        }
        return null
    }

    /** Whether the last look, at [last], is long enough ago. A clock that was set back counts as such. */
    internal fun isDue(now: Long, last: Long): Boolean = now - last !in 0 until TimeUnit.DAYS.toMillis(1)

    /** The daily look, called where nobody is waiting for the keyboard. Notifies of each release once. */
    fun checkDaily(context: Context) {
        val app = context.applicationContext
        if (!UserManagerCompat.isUserUnlocked(app)) return
        val prefs by FlorisPreferenceStore
        if (!prefs.internal.updateCheckEnabled.get()) return
        if (!isDue(System.currentTimeMillis(), prefs.internal.updateCheckedAt.get())) return
        launchOnce {
            // Before the request: without a network this would otherwise try again at every turn.
            prefs.internal.updateCheckedAt.set(System.currentTimeMillis())
            val release = runCatching { newer() }.getOrNull() ?: return@launchOnce
            _state.value = State.Available(release)
            if (prefs.internal.updateNotifiedCode.get() < release.versionCode && notify(app, release)) {
                prefs.internal.updateNotifiedCode.set(release.versionCode)
            }
        }
    }

    /** The look the user asked for. */
    fun check() = launchOnce {
        _state.value = State.Checking
        _state.value = runCatching { newer() }.fold(
            onSuccess = { if (it != null) State.Available(it) else State.UpToDate },
            onFailure = { State.Failed(null) },
        )
    }

    fun install(context: Context, release: Release) {
        val app = context.applicationContext
        launchOnce {
            _state.value = State.Downloading(release, 0)
            runCatching { downloadAndCommit(app, release) }.onFailure { _state.value = State.Failed(release) }
        }
    }

    @Synchronized
    private fun launchOnce(block: suspend () -> Unit) {
        if (job?.isActive == true) return
        job = scope.launch { block() }
    }

    private fun newer(): Release? {
        val request = Request.Builder().url(LATEST)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "Dictator")
            .build()
        client.newCall(request).execute().use { response ->
            // No release published yet.
            if (response.code == 404) return null
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            return parse(response.body.string())?.takeIf { it.versionCode > BuildConfig.VERSION_CODE }
        }
    }

    /** Streams the APK straight into the system installer's session, so it never lies in our storage. */
    private fun downloadAndCommit(context: Context, release: Release) {
        val installer = context.packageManager.packageInstaller
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(release.size)
            // From the second update on Android lets the app that installed itself do it without asking.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                val digest = MessageDigest.getInstance("SHA-256")
                client.newCall(Request.Builder().url(release.url).build()).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                    session.openWrite("base.apk", 0, release.size).use { out ->
                        val input = response.body.byteStream()
                        val buffer = ByteArray(1 shl 16)
                        var done = 0L
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            digest.update(buffer, 0, n)
                            done += n
                            _state.value = State.Downloading(release, (done * 100 / release.size).toInt().coerceIn(0, 100))
                        }
                        session.fsync(out)
                    }
                }
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actual.equals(release.sha256, ignoreCase = true)) throw IOException("checksum mismatch")
                _state.value = State.Installing(release)
                val result = Intent(context, InstallResultReceiver::class.java)
                // Mutable: the installer writes its answer into it. The intent itself names our own class.
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                session.commit(PendingIntent.getBroadcast(context, id, result, flags).intentSender)
            }
        } catch (e: Throwable) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    private fun onInstallResult(context: Context, intent: Intent) {
        val release = (_state.value as? State.Installing)?.release
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            // On success this process is replaced before anyone could read the state.
            PackageInstaller.STATUS_SUCCESS -> _state.value = State.Idle
            // Declining the system's question is a change of mind, not a failure.
            PackageInstaller.STATUS_FAILURE_ABORTED ->
                _state.value = release?.let { State.Available(it) } ?: State.Idle
            else -> _state.value = State.Failed(release)
        }
    }

    /** False when notifications are not allowed; the card on the home screen still tells of the update. */
    @SuppressLint("MissingPermission")
    private fun notify(context: Context, release: Release): Boolean {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return false
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.stringRes(R.string.update__channel), NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            context, NOTIFICATION_ID,
            Intent(context, FlorisAppActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        manager.notify(
            NOTIFICATION_ID,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(context.stringRes(R.string.update__available, "version" to release.versionName))
                .setContentText(context.stringRes(R.string.update__tap_to_install))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
        return true
    }

    class InstallResultReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = onInstallResult(context, intent)
    }
}
