/*
 * Copyright (C) 2026 Dictator
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.dictate.translate

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import dev.patrickgold.florisboard.dictate.Raya
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The translator of Raya, the voice assistant of the same owner: it runs on the phone, in a process of hers, and
 * answers this keyboard because it knows its certificate. The words between them are in docs/translator-bridge.md of
 * her project; here is a copy, to be changed together with it.
 *
 * Main thread only. The connection is what keeps the model in memory, about a gigabyte and a half of it, so it is
 * held while the bar is open and [release]d half a minute after.
 */
object RayaTranslator {
    sealed interface Result {
        /** [doubt]: a number or a currency of the text is missing in the translation. */
        data class Translated(val text: String, val from: String, val to: String, val doubt: Boolean) : Result
        data class Failed(val why: Trouble) : Result
    }

    enum class Trouble { NO_RAYA, NO_MODEL, LANGUAGE, TOO_LONG, BROKEN }

    private const val APP = "com.davnozdu.openvision"
    private const val HELLO = 1
    private const val TRANSLATE = 2
    private const val CANCEL = 3
    private const val STATE = 11
    private const val DONE = 13
    private const val FAILED = 14

    /** The first text waits until the model is loaded, which takes some seconds. */
    private const val TIMEOUT_MS = 90_000L
    private const val HELLO_TIMEOUT_MS = 8_000L
    private const val KEEP_MS = 30_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var leaving: Job? = null
    private var line: Line? = null

    private class Line : ServiceConnection {
        val door = CompletableDeferred<Messenger?>()
        val pending = HashMap<Int, CompletableDeferred<Bundle?>>()
        var number = 0
        var dead = false

        val ear = Messenger(Handler(Looper.getMainLooper()) { message ->
            if (message.what == STATE || message.what == DONE || message.what == FAILED) {
                pending.remove(message.arg1)?.complete(message.data)
            }
            true
        })

        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            door.complete(binder?.let(::Messenger))
        }

        // Its process has ended or was ended. The next request starts a new connection.
        override fun onServiceDisconnected(name: ComponentName?) = lost()
        override fun onBindingDied(name: ComponentName?) = lost()
        override fun onNullBinding(name: ComponentName?) = lost()

        private fun lost() {
            dead = true
            door.complete(null)
            val waiting = pending.values.toList()
            pending.clear()
            waiting.forEach { it.complete(null) }
        }
    }

    /** Loads the model, so that it is ready by the time something is typed. `null`: all is well. */
    suspend fun warm(context: Context): Trouble? {
        val line = connect(context) ?: return missing(context)
        val state = request(line, HELLO, HELLO_TIMEOUT_MS) { putBoolean("warm", true) } ?: return Trouble.BROKEN
        return if (state.getBoolean("ready")) null else Trouble.NO_MODEL
    }

    /** [from]: `null` when the text itself has to tell; then [hint] is the guess for one too short for it. */
    suspend fun translate(context: Context, text: String, from: String?, hint: String?, to: String): Result {
        val line = connect(context) ?: return Result.Failed(missing(context))
        val answer = request(line, TRANSLATE, TIMEOUT_MS) {
            putString("text", text)
            putString("to", to)
            putString("from", from)
            putString("hint", hint)
        } ?: return Result.Failed(Trouble.BROKEN)
        return when (answer.getString("why")) {
            null -> Result.Translated(
                text = answer.getString("text").orEmpty(),
                from = answer.getString("from") ?: to,
                to = answer.getString("to") ?: to,
                doubt = answer.getBoolean("doubt"),
            )
            "model" -> Result.Failed(Trouble.NO_MODEL)
            "language" -> Result.Failed(Trouble.LANGUAGE)
            "long" -> Result.Failed(Trouble.TOO_LONG)
            else -> Result.Failed(Trouble.BROKEN)
        }
    }

    /** Lets go of the model in [KEEP_MS], unless somebody needs it before. */
    fun release(context: Context) {
        val app = context.applicationContext
        leaving?.cancel()
        leaving = scope.launch {
            delay(KEEP_MS)
            leave(app)
        }
    }

    /** Opens Raya where the model is downloaded. */
    fun openSettings(context: Context) {
        runCatching {
            context.startActivity(
                Intent().setClassName(APP, "$APP.MainActivity")
                    .putExtra("$APP.TRANSLATOR", true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    private suspend fun request(line: Line, what: Int, patience: Long, fill: Bundle.() -> Unit): Bundle? {
        val door = withTimeoutOrNull(HELLO_TIMEOUT_MS) { line.door.await() } ?: run {
            line.dead = true
            return null
        }
        val number = ++line.number
        val answer = CompletableDeferred<Bundle?>()
        line.pending[number] = answer
        var over = false
        return try {
            door.send(Message.obtain(null, what, number, 0).apply {
                data = Bundle().apply(fill)
                replyTo = line.ear
            })
            withTimeoutOrNull(patience) { answer.await() }.also {
                over = true
                if (it == null) line.dead = true
            }
        } catch (_: RemoteException) {
            over = true
            line.dead = true
            null
        } finally {
            line.pending.remove(number)
            // The text went on: a newer request takes its place by itself, and nothing else may be coming.
            if (!over && what == TRANSLATE && line.number == number) {
                runCatching { door.send(Message.obtain(null, CANCEL, number, 0).apply { replyTo = line.ear }) }
            }
        }
    }

    private val service = Intent().setClassName(APP, "$APP.translate.TranslatorService")

    /** Why there is no connection: no Raya, or one from before she translated; or the phone does not let it be made. */
    private fun missing(context: Context): Trouble {
        val there = Raya.available(context) &&
            runCatching { context.packageManager.resolveService(service, 0) }.getOrNull() != null
        return if (there) Trouble.BROKEN else Trouble.NO_RAYA
    }

    private fun connect(context: Context): Line? {
        leaving?.cancel()
        val app = context.applicationContext
        if (line?.dead == true) leave(app)
        line?.let { return it }
        // Also makes sure that it is really Raya: what is typed goes there.
        if (!Raya.available(app)) return null
        val fresh = Line()
        val bound = runCatching {
            app.bindService(service, fresh, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)
        if (!bound) {
            runCatching { app.unbindService(fresh) }
            return null
        }
        line = fresh
        return fresh
    }

    private fun leave(app: Context) {
        line?.let { runCatching { app.unbindService(it) } }
        line = null
    }
}
