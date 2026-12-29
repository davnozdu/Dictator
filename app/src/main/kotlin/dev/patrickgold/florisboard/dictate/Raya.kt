package dev.patrickgold.florisboard.dictate

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import dev.patrickgold.florisboard.FlorisImeService

internal object Raya {
    private const val APP = "com.davnozdu.openvision"
    private const val RELEASE = "https://github.com/davnozdu/raya/releases/tag/apk"
    private val certificate = "576be2d698f6832999fd17a2064aaaaa337461a05f22669855a8f676417f8738"
        .chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun target() = Intent(Intent.ACTION_SEND).setClassName(APP, "$APP.AskRayaActivity")
        .setType("text/plain").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun available(context: Context): Boolean = runCatching {
        val pm = context.packageManager
        Build.VERSION.SDK_INT >= 31 &&
            pm.hasSigningCertificate(APP, certificate, PackageManager.CERT_INPUT_SHA256) &&
            pm.resolveActivity(target(), 0)?.activityInfo?.exported == true
    }.getOrDefault(false)

    fun download(context: Context) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(RELEASE)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { Toast.makeText(context, RELEASE, Toast.LENGTH_LONG).show() }
    }

    fun ask(context: Context, selected: Boolean) {
        if (!available(context)) {
            FlorisImeService.launchSettings("settings/dictate")
            return
        }
        val text = if (selected) FlorisImeService.currentInputConnection()?.getSelectedText(0)?.toString().orEmpty() else ""
        if (text.length > 24000 || text.contains("dictator://clipboard/")) {
            Toast.makeText(context, "Выберите более короткий текст без ссылок подключения", Toast.LENGTH_LONG).show()
            return
        }
        runCatching { context.startActivity(target().putExtra(Intent.EXTRA_TEXT, text)) }
            .onFailure { Toast.makeText(context, "Не удалось открыть Раю", Toast.LENGTH_SHORT).show() }
    }
}
